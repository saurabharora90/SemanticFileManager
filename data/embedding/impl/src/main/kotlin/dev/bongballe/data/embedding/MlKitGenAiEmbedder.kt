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
import dev.bongballe.libs.base.ManagedClientHolder
import dev.bongballe.libs.base.closeQuietly
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.truncateSurrogateSafe
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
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
 * Coordinates model acquisition, leasing, centralized error eviction, and teardown with
 * [ManagedClientHolder] so non-blocking callers (`allowDownload = false`) never stall behind
 * downloads and `close()` waits for in-flight inference coroutines to unwind before releasing
 * native handles.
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

  private val modelHolder = ManagedClientHolder<LoadedModel, AcquireFailure>(
    closedMessage = "ML Kit GenAI EmbeddingModel was closed.",
    downloadingFailure = AcquireFailure.DownloadDeferred,
    retryFailure = AcquireFailure.Retry,
    racedCloseFailure = AcquireFailure.TransientError(),
    shouldRetryFailure = { allowDownload, failure ->
      allowDownload && failure is AcquireFailure.DownloadDeferred
    },
  )

  override suspend fun checkStatus(): EmbedderStatus = withContext(ioContext) {
    val currentHandle = modelHolder.currentHandleOrNull()
    if (currentHandle != null) {
      if (!isLoadedModelDeprecated(currentHandle)) {
        return@withContext EmbedderStatus.Ready(currentHandle.value.descriptor)
      }
      modelHolder.evict(currentHandle)
    } else if (modelHolder.isDownloading()) {
      return@withContext EmbedderStatus.Downloading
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
        is ManagedClientHolder.AcquireResult.Ready -> EmbedderResolution.Ready(outcome.handle.value.descriptor)
        is ManagedClientHolder.AcquireResult.Failed -> when (val failure = outcome.failure) {
          AcquireFailure.Unavailable -> EmbedderResolution.Unavailable
          AcquireFailure.DownloadDeferred,
          AcquireFailure.Retry,
          -> EmbedderResolution.TransientError()
          is AcquireFailure.TransientError -> EmbedderResolution.TransientError(failure.cause)
          is AcquireFailure.QuotaExceeded -> throw failure.exception
        }
      }
    }

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray =
    withContext(ioContext) {
      val handle = when (val outcome = acquireModel(allowDownload = true)) {
        is ManagedClientHolder.AcquireResult.Ready -> outcome.handle
        is ManagedClientHolder.AcquireResult.Failed -> when (val failure = outcome.failure) {
          AcquireFailure.Unavailable ->
            error("ML Kit GenAI EmbeddingModel is unavailable on this device.")
          AcquireFailure.DownloadDeferred,
          AcquireFailure.Retry,
          -> throw EmbedderTransientException("ML Kit GenAI EmbeddingModel is transiently unavailable.")
          is AcquireFailure.TransientError ->
            throw EmbedderTransientException(
              "ML Kit GenAI EmbeddingModel is transiently unavailable.",
              failure.cause,
            )
          is AcquireFailure.QuotaExceeded -> throw failure.exception
        }
      }
      val taskConfig = task.toTaskConfig(title)
      val result = try {
        modelHolder.use(
          handle = handle,
          onClosed = { ce ->
            throw EmbedderTransientException("ML Kit GenAI EmbeddingModel was closed during inference.", ce)
          },
          shouldEvict = { error ->
            error is RemoteException || (error is IllegalStateException && isPermanentInCauseChain(error))
          },
        ) { loaded ->
          embedWithBudgetAndRetry(
            model = loaded.model,
            rawText = text,
            taskConfig = taskConfig,
            outputDimension = loaded.requestedOutputDimension,
          )
        }
      } catch (e: RemoteException) {
        throw EmbedderTransientException("Android AICore connection interrupted.", e)
      }
      val normalized = VectorMath.l2Normalize(result.embedding.vector)
      if (normalized.all { it == 0f } && normalized.isNotEmpty()) {
        normalized[0] = 1.0f
      }
      normalized
    }

  override fun close() {
    modelHolder.close()
  }

  private fun isPermanentInCauseChain(error: Throwable): Boolean =
    generateSequence<Throwable>(error) { it.cause }.any {
      it is GenAiException && isPermanentErrorCode(it.errorCode)
    }

  private class ModelClosedDuringCheckException : RuntimeException()

  private suspend fun isLoadedModelDeprecated(handle: ManagedClientHolder.Handle<LoadedModel>): Boolean {
    val loaded = handle.value
    val nowNanos = System.nanoTime()
    val previousNanos = loaded.lastDeprecationCheckNanos.get()
    if (nowNanos - previousNanos < deprecationCheckInterval.inWholeNanoseconds) {
      return false
    }
    if (!loaded.lastDeprecationCheckNanos.compareAndSet(previousNanos, nowNanos)) {
      return false
    }
    return try {
      modelHolder.use(
        handle = handle,
        onClosed = { throw ModelClosedDuringCheckException() },
        shouldEvict = { it is RemoteException },
      ) { current ->
        current.model.isDeprecated()
      }
    } catch (_: ModelClosedDuringCheckException) {
      true
    } catch (ce: CancellationException) {
      loaded.lastDeprecationCheckNanos.compareAndSet(nowNanos, previousNanos)
      throw ce
    } catch (e: RemoteException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check RemoteException: ${e.asLog()}" }
      true
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check failed: ${e.asLog()}" }
      false
    }
  }

  private class LoadedModel(
    val model: EmbeddingModel,
    val descriptor: EmbedderDescriptor,
    val requestedOutputDimension: Int?,
  ) : AutoCloseable {
    val lastDeprecationCheckNanos = AtomicLong(System.nanoTime())

    override fun close() {
      model.close()
    }
  }

  private sealed interface AcquireFailure {
    data object Unavailable : AcquireFailure
    data object DownloadDeferred : AcquireFailure
    data class TransientError(val cause: Throwable? = null) : AcquireFailure
    data class QuotaExceeded(val exception: EmbeddingQuotaExceededException) : AcquireFailure
    data object Retry : AcquireFailure
  }

  private suspend fun acquireModel(
    allowDownload: Boolean,
  ): ManagedClientHolder.AcquireResult<LoadedModel, AcquireFailure> = modelHolder.acquire(
    allowDownload = allowDownload,
    isStale = ::isLoadedModelDeprecated,
    factory = ::acquireReadyModel,
  )

  @Suppress("TooGenericExceptionCaught")
  private suspend fun acquireReadyModel(
    allowDownload: Boolean,
  ): ManagedClientHolder.FactoryResult<LoadedModel, AcquireFailure> {
    var models: List<EmbeddingModel> = emptyList()
    var selected: EmbeddingModel? = null
    var retained = false
    return try {
      models = modelsProvider()
      selected = selectPreferredModel(models)
      val model = selected ?: return ManagedClientHolder.FactoryResult.Failed(AcquireFailure.Unavailable)

      val statusFailure = ensureModelStatusReady(model, allowDownload)
      if (statusFailure != null) {
        return ManagedClientHolder.FactoryResult.Failed(statusFailure)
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
        return ManagedClientHolder.FactoryResult.Failed(AcquireFailure.Unavailable)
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
      ManagedClientHolder.FactoryResult.Ready(loaded)
    } catch (ce: CancellationException) {
      throw ce
    } catch (qe: EmbeddingQuotaExceededException) {
      ManagedClientHolder.FactoryResult.Failed(AcquireFailure.QuotaExceeded(qe))
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) {
        "ML Kit GenAI model acquisition failed (errorCode=${e.errorCode}): ${e.asLog()}"
      }
      val translated = translateGenAiException(e)
      ManagedClientHolder.FactoryResult.Failed(
        when {
          translated is EmbeddingQuotaExceededException -> AcquireFailure.QuotaExceeded(translated)
          isPermanentErrorCode(e.errorCode) -> AcquireFailure.Unavailable
          else -> AcquireFailure.TransientError(translated)
        },
      )
    } catch (t: Throwable) {
      logcat(LogPriority.WARN) { "ML Kit GenAI embedding transiently unavailable: ${t.asLog()}" }
      ManagedClientHolder.FactoryResult.Failed(AcquireFailure.TransientError(t))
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
  ): AcquireFailure? {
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
          AcquireFailure.DownloadDeferred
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
        AcquireFailure.Unavailable
      }
      else -> {
        logcat(LogPriority.WARN) {
          "ML Kit GenAI model ${model.getModelSignature()} not ready: status=$initialStatus"
        }
        AcquireFailure.TransientError()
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
