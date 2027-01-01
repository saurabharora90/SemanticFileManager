package dev.bongballe.data.embedding

import android.os.RemoteException
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.embedding.Content
import com.google.mlkit.genai.embedding.EmbeddingGeneration
import com.google.mlkit.genai.embedding.EmbeddingModel
import com.google.mlkit.genai.embedding.EmbeddingRequest
import com.google.mlkit.genai.embedding.EmbeddingResult
import com.google.mlkit.genai.embedding.TaskConfig
import com.google.mlkit.genai.embedding.TextPart
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.LeasedResource
import dev.bongballe.libs.base.closeQuietly
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.truncateSurrogateSafe
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * On-device ML Kit GenAI Embeddings backend (AICore / EmbeddingGemma).
 *
 * Uses Matryoshka Representation Learning (MRL) truncation to [targetDimension] when supported by
 * the active model, enforces token-limit budgeting with UTF-16 surrogate-safe truncation, retries
 * transient `BUSY` responses, and propagates `PER_APP_BATTERY_USE_QUOTA_EXCEEDED` as
 * [EmbeddingQuotaExceededException] so background workers pause instead of spin-retrying.
 *
 * Coordinates model acquisition and teardown with a lock-free [AtomicReference] state machine,
 * single-flight [CompletableDeferred], and [LeasedResource] drain barrier so non-blocking callers
 * (`allowDownload = false`) never stall behind downloads and `close()` waits for in-flight
 * inference coroutines to unwind before releasing native handles.
 *
 * Returns [EmbedderResolution.Unavailable] from [resolveDescriptor] on permanent incompatibility
 * or [targetDimension] mismatch, and [EmbedderResolution.TransientError] on transient AICore
 * errors, without sticky-caching unavailability so later syncs retry once available.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TextEmbedder>())
class MlKitGenAiEmbedder internal constructor(
  private val targetDimension: Int = DEFAULT_TARGET_DIMENSION,
  private val ioContext: CoroutineContext = Dispatchers.IO,
  private val sleep: suspend (Long) -> Unit = { delay(it) },
  private val deprecationCheckInterval: Duration = DEFAULT_DEPRECATION_CHECK_INTERVAL,
  private val modelsProvider: suspend () -> List<EmbeddingModel> = {
    EmbeddingGeneration.getEmbeddingModels()
  },
) : TextEmbedder,
  AutoCloseable {

  @Inject
  constructor(
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    targetDimension = DEFAULT_TARGET_DIMENSION,
    ioContext = ioContext,
  )

  private val state = AtomicReference<ModelState>(ModelState.Empty)

  override suspend fun checkStatus(): EmbedderStatus = withContext(ioContext) {
    val current: ModelState = state.get()
    when (current) {
      is ModelState.Ready -> {
        if (!isLoadedModelDeprecated(current.loaded)) {
          return@withContext EmbedderStatus.Ready(current.loaded.descriptor)
        }
        if (state.compareAndSet(current, ModelState.Empty)) {
          current.loaded.close()
        }
      }
      is ModelState.Acquiring -> {
        if (current.allowDownload) {
          return@withContext EmbedderStatus.Downloading
        }
      }
      ModelState.Empty -> Unit
    }

    var models: List<EmbeddingModel> = emptyList()
    try {
      models = modelsProvider()
      val selected = selectPreferredModel(models) ?: return@withContext EmbedderStatus.Unavailable
      when (selected.checkStatus()) {
        FeatureStatus.AVAILABLE -> {
          val supportedDimensions = selected.getMetadata()?.supportedOutputDimensions.orEmpty()
          if (supportedDimensions.isNotEmpty() && targetDimension !in supportedDimensions) {
            EmbedderStatus.Unavailable
          } else {
            EmbedderStatus.Ready(
              EmbedderDescriptor(
                modelSignature = selected.getModelSignature(),
                dimension = targetDimension,
              ),
            )
          }
        }
        FeatureStatus.DOWNLOADABLE -> EmbedderStatus.DownloadPending
        FeatureStatus.DOWNLOADING -> EmbedderStatus.Downloading
        FeatureStatus.UNAVAILABLE -> EmbedderStatus.Unavailable
        else -> EmbedderStatus.TransientError()
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: EmbeddingQuotaExceededException) {
      EmbedderStatus.QuotaExceeded
    } catch (e: GenAiException) {
      val translated = translateGenAiException(e)
      when {
        translated is EmbeddingQuotaExceededException -> EmbedderStatus.QuotaExceeded
        isPermanentErrorCode(e.errorCode) -> EmbedderStatus.Unavailable
        else -> EmbedderStatus.TransientError(translated)
      }
    } catch (e: RemoteException) {
      logcat(LogPriority.WARN) { "ML Kit GenAI embedding status probe failed: ${e.asLog()}" }
      EmbedderStatus.TransientError(e)
    } finally {
      models.forEach { it.closeQuietly() }
    }
  }

  override suspend fun resolveDescriptor(allowDownload: Boolean): EmbedderResolution =
    withContext(ioContext) {
      when (val outcome = acquireModel(allowDownload = allowDownload)) {
        is AcquireOutcome.Ready -> EmbedderResolution.Ready(outcome.loaded.descriptor)
        AcquireOutcome.Unavailable -> EmbedderResolution.Unavailable
        AcquireOutcome.DownloadDeferred -> EmbedderResolution.TransientError()
        is AcquireOutcome.TransientError -> EmbedderResolution.TransientError(outcome.cause)
        is AcquireOutcome.QuotaExceeded -> throw outcome.exception
        AcquireOutcome.Retry -> EmbedderResolution.TransientError()
      }
    }

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray =
    withContext(ioContext) {
      val loaded = when (val outcome = acquireModel(allowDownload = true)) {
        is AcquireOutcome.Ready -> outcome.loaded
        AcquireOutcome.Unavailable ->
          error("ML Kit GenAI EmbeddingModel is unavailable on this device.")
        AcquireOutcome.DownloadDeferred,
        AcquireOutcome.Retry,
        -> throw EmbedderTransientException("ML Kit GenAI EmbeddingModel is transiently unavailable.")
        is AcquireOutcome.TransientError ->
          throw EmbedderTransientException(
            "ML Kit GenAI EmbeddingModel is transiently unavailable.",
            outcome.cause,
          )
        is AcquireOutcome.QuotaExceeded -> throw outcome.exception
      }
      val taskConfig = task.toTaskConfig(title)
      val result = try {
        loaded.lease.withLease(
          onClosed = { ce ->
            throw EmbedderTransientException("ML Kit GenAI EmbeddingModel was closed during inference.", ce)
          },
        ) { handle ->
          embedWithBudgetAndRetry(
            model = handle.model,
            rawText = text,
            taskConfig = taskConfig,
            outputDimension = loaded.requestedOutputDimension,
          )
        }
      } catch (e: RemoteException) {
        evictLoadedModel(loaded)
        throw EmbedderTransientException("Android AICore connection interrupted.", e)
      } catch (e: IllegalStateException) {
        val isPermanent =
          generateSequence<Throwable>(e) { it.cause }.any {
            it is GenAiException && isPermanentErrorCode(it.errorCode)
          }
        if (isPermanent) {
          evictLoadedModel(loaded)
        }
        throw e
      }
      val normalized = VectorMath.l2Normalize(result.embedding.vector)
      if (normalized.all { it == 0f } && normalized.isNotEmpty()) {
        normalized[0] = 1.0f
      }
      normalized
    }

  override fun close() {
    val previous: ModelState = state.getAndSet(ModelState.Empty)
    when (previous) {
      is ModelState.Ready -> previous.loaded.close()
      is ModelState.Acquiring,
      ModelState.Empty,
      -> Unit
    }
  }

  private fun evictLoadedModel(loaded: LoadedModel) {
    val current = state.get()
    if (current is ModelState.Ready && current.loaded === loaded) {
      if (state.compareAndSet(current, ModelState.Empty)) {
        loaded.close()
      }
    }
  }

  private class ModelClosedDuringCheckException : RuntimeException()

  private suspend fun isLoadedModelDeprecated(loaded: LoadedModel): Boolean {
    val nowNanos = System.nanoTime()
    val previousNanos = loaded.lastDeprecationCheckNanos.get()
    if (nowNanos - previousNanos < deprecationCheckInterval.inWholeNanoseconds) {
      return false
    }
    if (!loaded.lastDeprecationCheckNanos.compareAndSet(previousNanos, nowNanos)) {
      return false
    }
    return try {
      loaded.lease.withLease(onClosed = { throw ModelClosedDuringCheckException() }) { handle ->
        handle.model.isDeprecated()
      }
    } catch (_: ModelClosedDuringCheckException) {
      true
    } catch (ce: CancellationException) {
      loaded.lastDeprecationCheckNanos.compareAndSet(nowNanos, previousNanos)
      throw ce
    } catch (e: RemoteException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check RemoteException: ${e.asLog()}" }
      evictLoadedModel(loaded)
      true
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check failed: ${e.asLog()}" }
      loaded.lastDeprecationCheckNanos.compareAndSet(nowNanos, previousNanos)
      false
    }
  }

  private class CloseableEmbeddingModel(val model: EmbeddingModel) : AutoCloseable {
    override fun close() {
      model.close()
    }
  }

  private class LoadedModel(
    val model: EmbeddingModel,
    val descriptor: EmbedderDescriptor,
    val requestedOutputDimension: Int?,
  ) {
    val lastDeprecationCheckNanos = AtomicLong(System.nanoTime())
    val lease = LeasedResource(
      resource = CloseableEmbeddingModel(model),
      closedMessage = "ML Kit GenAI EmbeddingModel was closed.",
    )

    fun close() {
      lease.close()
    }
  }

  private sealed interface AcquireOutcome {
    data class Ready(val loaded: LoadedModel) : AcquireOutcome
    data object Unavailable : AcquireOutcome
    data object DownloadDeferred : AcquireOutcome
    data class TransientError(val cause: Throwable? = null) : AcquireOutcome
    data class QuotaExceeded(val exception: EmbeddingQuotaExceededException) : AcquireOutcome
    data object Retry : AcquireOutcome
  }

  private sealed interface ModelState {
    data object Empty : ModelState
    data class Acquiring(val allowDownload: Boolean, val deferred: CompletableDeferred<AcquireOutcome>) : ModelState
    data class Ready(val loaded: LoadedModel) : ModelState
  }

  private suspend fun acquireModel(allowDownload: Boolean): AcquireOutcome {
    while (true) {
      val current: ModelState = state.get()
      when (current) {
        is ModelState.Ready -> {
          if (!isLoadedModelDeprecated(current.loaded)) {
            return AcquireOutcome.Ready(current.loaded)
          }
          if (state.compareAndSet(current, ModelState.Empty)) {
            current.loaded.close()
          }
        }
        is ModelState.Acquiring -> {
          if (!allowDownload && current.allowDownload) {
            return AcquireOutcome.DownloadDeferred
          }
          val outcome = current.deferred.await()
          val shouldRetry =
            outcome is AcquireOutcome.Retry || (outcome is AcquireOutcome.DownloadDeferred && allowDownload)
          if (!shouldRetry) {
            return outcome
          }
        }
        ModelState.Empty -> {
          val acquiring = ModelState.Acquiring(
            allowDownload = allowDownload,
            deferred = CompletableDeferred(),
          )
          if (state.compareAndSet(ModelState.Empty, acquiring)) {
            return runAcquisition(acquiring, allowDownload)
          }
        }
      }
    }
  }

  private suspend fun runAcquisition(
    acquiring: ModelState.Acquiring,
    allowDownload: Boolean,
  ): AcquireOutcome {
    var published = false
    try {
      val outcome = acquireReadyModel(allowDownload = allowDownload)
      if (outcome is AcquireOutcome.Ready) {
        return if (state.compareAndSet(acquiring, ModelState.Ready(outcome.loaded))) {
          published = true
          acquiring.deferred.complete(outcome)
          outcome
        } else {
          // close() raced while acquiring; release the handle immediately and report transient error.
          outcome.loaded.close()
          val raced = AcquireOutcome.TransientError()
          published = true
          acquiring.deferred.complete(raced)
          raced
        }
      }
      state.compareAndSet(acquiring, ModelState.Empty)
      published = true
      acquiring.deferred.complete(outcome)
      return outcome
    } catch (ce: CancellationException) {
      state.compareAndSet(acquiring, ModelState.Empty)
      published = true
      acquiring.deferred.complete(AcquireOutcome.Retry)
      throw ce
    } finally {
      if (!published) {
        state.compareAndSet(acquiring, ModelState.Empty)
        acquiring.deferred.complete(AcquireOutcome.Retry)
      }
    }
  }

  @Suppress("TooGenericExceptionCaught")
  private suspend fun acquireReadyModel(allowDownload: Boolean): AcquireOutcome {
    var models: List<EmbeddingModel> = emptyList()
    var selected: EmbeddingModel? = null
    var retained = false
    return try {
      models = modelsProvider()
      selected = selectPreferredModel(models)
      val model = selected ?: return AcquireOutcome.Unavailable

      val statusOutcome = ensureModelStatusReady(model, allowDownload)
      if (statusOutcome != null) {
        return statusOutcome
      }

      val supportedDimensions = model.getMetadata()?.supportedOutputDimensions.orEmpty()
      val requestedDim =
        targetDimension.takeIf { supportedDimensions.size > 1 && it in supportedDimensions }
      val actualDimension = resolveActualDimension(model, supportedDimensions, requestedDim)
      if (actualDimension != targetDimension) {
        logcat(LogPriority.WARN) {
          "ML Kit GenAI embedding dimension mismatch (expected=$targetDimension, actual=$actualDimension); " +
            "using keyword-only mode."
        }
        return AcquireOutcome.Unavailable
      }
      val modelSignature = model.getModelSignature()
      logcat(LogPriority.INFO) {
        "Acquired ML Kit GenAI model: signature=$modelSignature, supportedDims=$supportedDimensions, " +
          "requestedDim=$requestedDim, actualDim=$actualDimension"
      }
      val loaded = LoadedModel(
        model = model,
        descriptor = EmbedderDescriptor(modelSignature = modelSignature, dimension = actualDimension),
        requestedOutputDimension = requestedDim,
      )
      retained = true
      AcquireOutcome.Ready(loaded)
    } catch (ce: CancellationException) {
      throw ce
    } catch (qe: EmbeddingQuotaExceededException) {
      AcquireOutcome.QuotaExceeded(qe)
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) {
        "ML Kit GenAI model acquisition failed (errorCode=${e.errorCode}): ${e.asLog()}"
      }
      val translated = translateGenAiException(e)
      when {
        translated is EmbeddingQuotaExceededException -> AcquireOutcome.QuotaExceeded(translated)
        isPermanentErrorCode(e.errorCode) -> AcquireOutcome.Unavailable
        else -> AcquireOutcome.TransientError(translated)
      }
    } catch (t: Throwable) {
      logcat(LogPriority.WARN) { "ML Kit GenAI embedding transiently unavailable: ${t.asLog()}" }
      AcquireOutcome.TransientError(t)
    } finally {
      for (candidate in models) {
        if (!retained || candidate !== selected) {
          candidate.closeQuietly()
        }
      }
    }
  }

  private suspend fun ensureModelStatusReady(
    model: EmbeddingModel,
    allowDownload: Boolean,
  ): AcquireOutcome? {
    val initialStatus = model.checkStatus()
    return when (initialStatus) {
      FeatureStatus.AVAILABLE -> {
        logcat(LogPriority.INFO) { "Warming up ML Kit GenAI model: ${model.getModelSignature()}" }
        model.warmup()
        null
      }
      FeatureStatus.DOWNLOADABLE,
      FeatureStatus.DOWNLOADING,
      -> {
        if (!allowDownload) {
          logcat(LogPriority.DEBUG) {
            "Skipping ML Kit GenAI model download on non-blocking call (${model.getModelSignature()}), " +
              "status=$initialStatus"
          }
          AcquireOutcome.DownloadDeferred
        } else {
          logcat(LogPriority.INFO) {
            "Downloading ML Kit GenAI model (${model.getModelSignature()}), status=$initialStatus"
          }
          model.download().collect { downloadStatus ->
            if (downloadStatus is DownloadStatus.DownloadFailed) {
              throw downloadStatus.e
            }
          }
          logcat(LogPriority.INFO) { "Download complete; warming up ${model.getModelSignature()}" }
          model.warmup()
          null
        }
      }
      FeatureStatus.UNAVAILABLE -> {
        logcat(LogPriority.WARN) {
          "ML Kit GenAI model ${model.getModelSignature()} permanently unavailable: status=$initialStatus"
        }
        AcquireOutcome.Unavailable
      }
      else -> {
        logcat(LogPriority.WARN) {
          "ML Kit GenAI model ${model.getModelSignature()} not ready: status=$initialStatus"
        }
        AcquireOutcome.TransientError()
      }
    }
  }

  private fun isPermanentErrorCode(errorCode: Int): Boolean =
    errorCode == GenAiException.ErrorCode.NOT_SUPPORTED ||
      errorCode == GenAiException.ErrorCode.NOT_AVAILABLE ||
      errorCode == GenAiException.ErrorCode.FEATURE_NOT_FOUND ||
      errorCode == GenAiException.ErrorCode.AICORE_INCOMPATIBLE ||
      errorCode == GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE

  private suspend fun resolveActualDimension(
    model: EmbeddingModel,
    supportedDimensions: List<Int>,
    requestedDim: Int?,
  ): Int =
    when {
      requestedDim != null -> requestedDim
      supportedDimensions.size == 1 -> supportedDimensions.first()
      else -> {
        val probeRequest =
          EmbeddingRequest.Builder(Content(listOf(TextPart("probe"))))
            .setTaskConfig(TaskConfig.RetrievalQuery())
            .build()
        model.generateEmbedding(probeRequest).embedding.vector.size
      }
    }

  private suspend fun embedWithBudgetAndRetry(
    model: EmbeddingModel,
    rawText: String,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): EmbeddingResult {
    val budgeted = trimToTokenBudget(model, rawText, taskConfig, outputDimension)
    var candidate = budgeted.text
    val budgetConfirmed = budgeted.budgetConfirmed

    var busyAttempts = 0
    var overflowAttempts = 0
    while (true) {
      try {
        return model.generateEmbedding(buildRequest(candidate, taskConfig, outputDimension))
      } catch (e: GenAiException) {
        if (e.errorCode == GenAiException.ErrorCode.BUSY && busyAttempts < MAX_BUSY_RETRIES) {
          val retryMs = extractRetryDelayMillis(e) ?: (BASE_BUSY_DELAY_MS shl busyAttempts)
          busyAttempts += 1
          logcat(LogPriority.WARN) {
            "ML Kit embedding BUSY, retry attempt=$busyAttempts delayMs=$retryMs"
          }
          sleep(retryMs)
        } else if (
          e.errorCode == GenAiException.ErrorCode.REQUEST_TOO_LARGE &&
          canShrinkAfterOverflow(budgetConfirmed, candidate.length, overflowAttempts)
        ) {
          overflowAttempts += 1
          val nextLength = (candidate.length * 3) / 4
          logcat(LogPriority.WARN) {
            "ML Kit embedding REQUEST_TOO_LARGE, shrink attempt=$overflowAttempts " +
              "fromChars=${candidate.length} toChars=$nextLength"
          }
          candidate = truncateSurrogateSafe(candidate, nextLength)
        } else {
          throw translateInferenceGenAiException(e)
        }
      }
    }
  }

  private suspend fun trimToTokenBudget(
    model: EmbeddingModel,
    rawText: String,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): BudgetedText {
    val rawLimit = try {
      model.getTokenLimit()
    } catch (e: GenAiException) {
      if (e.errorCode == GenAiException.ErrorCode.NOT_SUPPORTED) {
        Int.MAX_VALUE
      } else {
        throw translateInferenceGenAiException(e)
      }
    }
    val hasNoLimit = rawLimit == Int.MAX_VALUE
    if (hasNoLimit) {
      return BudgetedText(text = rawText.trim(), budgetConfirmed = false)
    }

    val limit = rawLimit.takeIf { it > 0 } ?: DEFAULT_TOKEN_LIMIT
    var candidate = truncateSurrogateSafe(rawText.trim(), limit * APPROX_CHARS_PER_TOKEN)
    var budgetConfirmed = false
    var checking = true
    while (checking && candidate.length > MIN_TRUNCATED_CHARS) {
      val tokenCount = countTokensOrNull(model, buildRequest(candidate, taskConfig, outputDimension))
      when {
        tokenCount == null -> checking = false
        tokenCount <= limit -> {
          budgetConfirmed = true
          checking = false
        }
        else -> candidate = truncateSurrogateSafe(candidate, (candidate.length * 3) / 4)
      }
    }
    return BudgetedText(text = candidate, budgetConfirmed = budgetConfirmed)
  }

  private suspend fun countTokensOrNull(model: EmbeddingModel, request: EmbeddingRequest): Int? =
    try {
      model.countTokens(request).totalTokens
    } catch (e: GenAiException) {
      if (e.errorCode == GenAiException.ErrorCode.NOT_SUPPORTED) {
        null
      } else {
        throw translateInferenceGenAiException(e)
      }
    }

  private fun buildRequest(
    text: String,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): EmbeddingRequest {
    val safeText = text.ifBlank { " " }
    return EmbeddingRequest.Builder(Content(listOf(TextPart(safeText))))
      .setTaskConfig(taskConfig)
      .setOutputDimension(outputDimension)
      .build()
  }

  private fun canShrinkAfterOverflow(
    budgetConfirmed: Boolean,
    candidateLength: Int,
    overflowAttempts: Int,
  ): Boolean = !budgetConfirmed &&
    candidateLength > MIN_TRUNCATED_CHARS &&
    overflowAttempts < MAX_OVERFLOW_RETRIES

  private fun translateInferenceGenAiException(exception: GenAiException): Throwable {
    val translated = translateGenAiException(exception)
    return when {
      translated is EmbeddingQuotaExceededException -> translated
      isPermanentErrorCode(exception.errorCode) ->
        IllegalStateException(
          exception.message?.takeIf { it.isNotBlank() }
            ?: "ML Kit GenAI embedding permanently unavailable (errorCode=${exception.errorCode}).",
          exception,
        )
      else ->
        EmbedderTransientException(
          exception.message?.takeIf { it.isNotBlank() } ?: "ML Kit GenAI embedding failed.",
          exception,
        )
    }
  }

  private fun translateGenAiException(exception: GenAiException): Throwable {
    if (exception.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED) {
      val retryMs = extractRetryDelayMillis(exception) ?: DEFAULT_QUOTA_RETRY_MS
      logcat(LogPriority.WARN) {
        "ML Kit GenAI embedding quota exceeded (PER_APP_BATTERY_USE_QUOTA_EXCEEDED), retryMs=$retryMs"
      }
      return EmbeddingQuotaExceededException(
        message = "ML Kit GenAI embedding quota exceeded (retry in ${retryMs}ms).",
        retryDelayMillis = retryMs,
        cause = exception,
      )
    }
    return exception
  }

  private suspend fun selectPreferredModel(models: List<EmbeddingModel>): EmbeddingModel? {
    val active = models.mapNotNull { model ->
      if (isModelDeprecated(model)) {
        null
      } else {
        model to model.getModelSignature()
      }
    }
    for (preferred in PREFERRED_SIGNATURES) {
      val match = active.firstOrNull { (_, signature) -> preferred in signature }
      if (match != null) return match.first
    }
    return active.firstOrNull()?.first
  }

  private suspend fun isModelDeprecated(model: EmbeddingModel): Boolean =
    try {
      model.isDeprecated()
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check failed: ${e.asLog()}" }
      false
    } catch (e: RemoteException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check RemoteException: ${e.asLog()}" }
      false
    }

  private fun extractRetryDelayMillis(exception: GenAiException): Long? {
    val delayDuration = runCatching { exception.retryDelay }.getOrNull() ?: return null
    val millis = delayDuration.toMillis()
    return millis.takeIf { it > 0L }
  }

  private fun EmbeddingTask.toTaskConfig(title: String?): TaskConfig =
    when (this) {
      EmbeddingTask.RETRIEVAL_DOCUMENT -> TaskConfig.RetrievalDocument(title)
      EmbeddingTask.RETRIEVAL_QUERY -> TaskConfig.RetrievalQuery()
      EmbeddingTask.SIMILARITY -> TaskConfig.SemanticSimilarity()
      EmbeddingTask.CLUSTERING -> TaskConfig.Clustering()
    }

  private data class BudgetedText(val text: String, val budgetConfirmed: Boolean)

  companion object {
    const val DEFAULT_TARGET_DIMENSION = 256
    private const val DEFAULT_TOKEN_LIMIT = 256
    private const val APPROX_CHARS_PER_TOKEN = 4
    private const val MIN_TRUNCATED_CHARS = 32
    private const val MAX_BUSY_RETRIES = 3
    private const val MAX_OVERFLOW_RETRIES = 4
    private const val BASE_BUSY_DELAY_MS = 500L
    private const val DEFAULT_QUOTA_RETRY_MS = 3_600_000L
    private val DEFAULT_DEPRECATION_CHECK_INTERVAL = 5.minutes
    private val PREFERRED_SIGNATURES = listOf("embedding_gemma_v2", "embedding_gemma_v1")
  }
}

private fun EmbeddingModel.closeQuietly() {
  object : AutoCloseable {
    override fun close() {
      this@closeQuietly.close()
    }
  }.closeQuietly()
}
