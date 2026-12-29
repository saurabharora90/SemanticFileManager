package dev.bongballe.data.embedding

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.embedding.Content
import com.google.mlkit.genai.embedding.EmbeddingGeneration
import com.google.mlkit.genai.embedding.EmbeddingModel
import com.google.mlkit.genai.embedding.EmbeddingRequest
import com.google.mlkit.genai.embedding.EmbeddingResult
import com.google.mlkit.genai.embedding.TaskConfig
import com.google.mlkit.genai.embedding.TextPart
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Returns [EmbedderResolution.Unavailable] from [resolveDescriptor] on permanent incompatibility
 * or [targetDimension] mismatch, and [EmbedderResolution.TransientError] on transient AICore
 * errors, without sticky-caching unavailability so later syncs retry once available.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TextEmbedder>())
class MlKitGenAiEmbedder internal constructor(
  private val targetDimension: Int = DEFAULT_TARGET_DIMENSION,
  private val sleep: suspend (Long) -> Unit = { delay(it) },
  private val modelsProvider: suspend () -> List<EmbeddingModel> = {
    EmbeddingGeneration.getEmbeddingModels()
  },
) : TextEmbedder,
  AutoCloseable {

  @Inject
  constructor() : this(targetDimension = DEFAULT_TARGET_DIMENSION)

  private val modelMutex = Mutex()
  private val closeLock = Any()
  private var inFlightEmbeds = 0
  private var pendingCloseModel: EmbeddingModel? = null

  @Volatile private var activeModel: EmbeddingModel? = null

  @Volatile private var resolvedDescriptor: EmbedderDescriptor? = null

  @Volatile private var requestedOutputDimension: Int? = null

  @Suppress("TooGenericExceptionCaught")
  override suspend fun isAvailable(): Boolean {
    return try {
      val models = modelsProvider()
      try {
        val selected = selectPreferredModel(models)
        if (selected == null) {
          logcat(LogPriority.DEBUG) { "ML Kit GenAI embeddings: 0 models available" }
          return false
        }
        val status = selected.checkStatus()
        logcat(LogPriority.DEBUG) {
          "ML Kit GenAI embeddings: models=${models.size}, " +
            "selected=${selected.getModelSignature()}, status=$status"
        }
        status == FeatureStatus.AVAILABLE ||
          status == FeatureStatus.DOWNLOADABLE ||
          status == FeatureStatus.DOWNLOADING
      } finally {
        models.forEach { it.closeQuietly() }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (t: Throwable) {
      logcat(LogPriority.WARN) { "ML Kit GenAI embedding availability check failed: ${t.asLog()}" }
      false
    }
  }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun resolveDescriptor(allowDownload: Boolean): EmbedderResolution {
    return modelMutex.withLock {
      val existing = activeModel
      val existingDescriptor = resolvedDescriptor
      if (existing != null && existingDescriptor != null && !isModelDeprecated(existing)) {
        return@withLock EmbedderResolution.Ready(existingDescriptor)
      }
      try {
        when (val acquired = acquireReadyModelLocked(allowDownload = allowDownload)) {
          is ModelAcquireResult.Ready -> {
            val descriptor = resolvedDescriptor
            if (descriptor != null) {
              EmbedderResolution.Ready(descriptor)
            } else {
              logcat(LogPriority.WARN) {
                "Resolved descriptor missing for ${acquired.model.getModelSignature()}"
              }
              EmbedderResolution.TransientError()
            }
          }
          ModelAcquireResult.Unavailable -> EmbedderResolution.Unavailable
          is ModelAcquireResult.TransientError -> EmbedderResolution.TransientError(acquired.cause)
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (qe: EmbeddingQuotaExceededException) {
        throw qe
      } catch (e: GenAiException) {
        logcat(LogPriority.WARN) {
          "ML Kit GenAI embedding error (code=${e.errorCode}): ${e.asLog()}"
        }
        if (isPermanentErrorCode(e.errorCode)) {
          EmbedderResolution.Unavailable
        } else {
          EmbedderResolution.TransientError(e)
        }
      } catch (t: Throwable) {
        logcat(LogPriority.WARN) { "ML Kit GenAI embedding transiently unavailable: ${t.asLog()}" }
        EmbedderResolution.TransientError(t)
      }
    }
  }

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
    val (model, outputDimension) =
      modelMutex.withLock {
        val existing = activeModel
        val ready =
          if (existing != null && !isModelDeprecated(existing)) {
            existing
          } else {
            when (val acquired = acquireReadyModelLocked(allowDownload = true)) {
              is ModelAcquireResult.Ready -> acquired.model
              ModelAcquireResult.Unavailable ->
                error("ML Kit GenAI EmbeddingModel is unavailable on this device.")
              is ModelAcquireResult.TransientError ->
                throw EmbedderTransientException(
                  "ML Kit GenAI EmbeddingModel is transiently unavailable.",
                  acquired.cause,
                )
            }
          }
        synchronized(closeLock) {
          inFlightEmbeds += 1
          ready to requestedOutputDimension
        }
      }
    return try {
      val taskConfig = task.toTaskConfig(title)
      val result =
        embedWithBudgetAndRetry(
          model = model,
          rawText = text,
          taskConfig = taskConfig,
          outputDimension = outputDimension,
        )
      val normalized = VectorMath.l2Normalize(result.embedding.vector)
      if (normalized.all { it == 0f } && normalized.isNotEmpty()) {
        normalized[0] = 1.0f
      }
      normalized
    } finally {
      val deferredClose =
        synchronized(closeLock) {
          inFlightEmbeds -= 1
          if (inFlightEmbeds == 0 && pendingCloseModel != null) {
            val toClose = pendingCloseModel
            pendingCloseModel = null
            toClose
          } else {
            null
          }
        }
      deferredClose?.closeQuietly()
    }
  }

  override fun close() {
    val modelToCloseNow =
      synchronized(closeLock) {
        val model = activeModel
        activeModel = null
        resolvedDescriptor = null
        requestedOutputDimension = null
        if (model == null) {
          null
        } else if (inFlightEmbeds > 0) {
          pendingCloseModel = model
          null
        } else {
          model
        }
      }
    modelToCloseNow?.closeQuietly()
  }

  private sealed interface ModelAcquireResult {
    data class Ready(val model: EmbeddingModel) : ModelAcquireResult
    data object Unavailable : ModelAcquireResult
    data class TransientError(val cause: Throwable? = null) : ModelAcquireResult
  }

  private suspend fun acquireReadyModelLocked(allowDownload: Boolean): ModelAcquireResult {
    close()
    val models = modelsProvider()
    val selected = selectPreferredModel(models)
    models.filter { it !== selected }.forEach { it.closeQuietly() }
    if (selected == null) return ModelAcquireResult.Unavailable

    var retained = false
    try {
      val initialStatus = selected.checkStatus()
      when (initialStatus) {
        FeatureStatus.AVAILABLE -> {
          logcat(LogPriority.INFO) { "Warming up ML Kit GenAI model: ${selected.getModelSignature()}" }
          selected.warmup()
        }
        FeatureStatus.DOWNLOADABLE,
        FeatureStatus.DOWNLOADING,
        -> {
          if (!allowDownload) {
            logcat(LogPriority.DEBUG) {
              "Skipping ML Kit GenAI model download on non-blocking call (${selected.getModelSignature()}), " +
                "status=$initialStatus"
            }
            return ModelAcquireResult.TransientError()
          }
          logcat(LogPriority.INFO) {
            "Downloading ML Kit GenAI model (${selected.getModelSignature()}), status=$initialStatus"
          }
          selected.download().collect()
          logcat(LogPriority.INFO) { "Download complete; warming up ${selected.getModelSignature()}" }
          selected.warmup()
        }
        FeatureStatus.UNAVAILABLE -> {
          logcat(LogPriority.WARN) {
            "ML Kit GenAI model ${selected.getModelSignature()} permanently unavailable: status=$initialStatus"
          }
          return ModelAcquireResult.Unavailable
        }
        else -> {
          logcat(LogPriority.WARN) {
            "ML Kit GenAI model ${selected.getModelSignature()} not ready: status=$initialStatus"
          }
          return ModelAcquireResult.TransientError()
        }
      }

      val supportedDimensions = selected.getMetadata()?.supportedOutputDimensions.orEmpty()
      val requestedDim =
        targetDimension.takeIf { supportedDimensions.size > 1 && it in supportedDimensions }
      val actualDimension = resolveActualDimension(selected, supportedDimensions, requestedDim)
      if (actualDimension != targetDimension) {
        logcat(LogPriority.WARN) {
          "ML Kit GenAI embedding dimension mismatch (expected=$targetDimension, actual=$actualDimension); " +
            "using keyword-only mode."
        }
        return ModelAcquireResult.Unavailable
      }
      val modelSignature = selected.getModelSignature()
      logcat(LogPriority.INFO) {
        "Acquired ML Kit GenAI model: signature=$modelSignature, supportedDims=$supportedDimensions, " +
          "requestedDim=$requestedDim, actualDim=$actualDimension"
      }

      synchronized(closeLock) {
        activeModel = selected
        requestedOutputDimension = requestedDim
        resolvedDescriptor =
          EmbedderDescriptor(
            modelSignature = modelSignature,
            dimension = actualDimension,
          )
      }
      retained = true
      return ModelAcquireResult.Ready(selected)
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) {
        "ML Kit GenAI model acquisition failed (errorCode=${e.errorCode}): ${e.asLog()}"
      }
      throw translateGenAiException(e)
    } finally {
      if (!retained) {
        selected.closeQuietly()
      }
    }
  }

  private fun isPermanentErrorCode(errorCode: Int): Boolean =
    errorCode == GenAiException.ErrorCode.NOT_SUPPORTED ||
      errorCode == GenAiException.ErrorCode.NOT_AVAILABLE ||
      errorCode == GenAiException.ErrorCode.FEATURE_NOT_FOUND ||
      errorCode == GenAiException.ErrorCode.AICORE_INCOMPATIBLE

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
          throw translateGenAiException(e)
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
    val rawLimit = model.getTokenLimit()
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
        throw translateGenAiException(e)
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
    for (preferred in PREFERRED_SIGNATURES) {
      val match = models.firstOrNull { preferred in it.getModelSignature() }
      if (match != null) return match
    }
    return models.firstOrNull()
  }

  private suspend fun isModelDeprecated(model: EmbeddingModel): Boolean =
    try {
      model.isDeprecated()
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN) { "ML Kit deprecation check failed: ${e.asLog()}" }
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
    private val PREFERRED_SIGNATURES = listOf("embedding_gemma_v2", "embedding_gemma_v1")
  }
}

/**
 * Truncates [text] to at most [maxChars] UTF-16 code units without splitting a surrogate pair.
 */
internal fun truncateSurrogateSafe(text: String, maxChars: Int): String {
  if (maxChars <= 0) return ""
  if (text.length <= maxChars) return text
  var end = maxChars
  if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
    end -= 1
  }
  return text.substring(0, end).trimEnd()
}

@Suppress("TooGenericExceptionCaught")
internal fun AutoCloseable.closeQuietly() {
  try {
    close()
  } catch (_: Throwable) {
    // Best-effort resource cleanup.
  }
}

@Suppress("TooGenericExceptionCaught")
private fun EmbeddingModel.closeQuietly() {
  try {
    close()
  } catch (_: Throwable) {
    // Best-effort resource cleanup.
  }
}
