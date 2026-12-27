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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * On-device ML Kit GenAI Embeddings backend (AICore / EmbeddingGemma).
 *
 * Uses Matryoshka Representation Learning (MRL) truncation to [targetDimension] when supported by
 * the active model, enforces token-limit budgeting with UTF-16 surrogate-safe truncation, retries
 * transient `BUSY` responses, and propagates `PER_APP_BATTERY_USE_QUOTA_EXCEEDED` as
 * [EmbeddingQuotaExceededException] so background workers pause instead of spin-retrying.
 */
internal class MlKitGenAiEmbedder(
  private val targetDimension: Int = DEFAULT_TARGET_DIMENSION,
  private val sleep: suspend (Long) -> Unit = { delay(it) },
) : TextEmbedder,
  AutoCloseable {

  private val modelMutex = Mutex()
  private val closeLock = Any()
  private var inFlightEmbeds = 0
  private var pendingCloseModel: EmbeddingModel? = null

  @Volatile private var activeModel: EmbeddingModel? = null

  @Volatile private var resolvedDescriptor: EmbedderDescriptor? = null

  @Volatile private var requestedOutputDimension: Int? = null

  override suspend fun isAvailable(): Boolean {
    return try {
      val models = EmbeddingGeneration.getEmbeddingModels()
      try {
        val selected = selectPreferredModel(models) ?: return false
        val status = selected.checkStatus()
        status == FeatureStatus.AVAILABLE ||
          status == FeatureStatus.DOWNLOADABLE ||
          status == FeatureStatus.DOWNLOADING
      } finally {
        models.forEach { it.closeQuietly() }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
      false
    }
  }

  override suspend fun resolveDescriptor(): EmbedderDescriptor {
    modelMutex.withLock {
      val existing = activeModel
      val existingDescriptor = resolvedDescriptor
      if (existing != null && existingDescriptor != null && !isModelDeprecated(existing)) {
        return existingDescriptor
      }
      val ready =
        acquireReadyModelLocked()
          ?: error("ML Kit GenAI EmbeddingModel is unavailable on this device.")
      return resolvedDescriptor
        ?: error("Resolved descriptor missing for ${ready.getModelSignature()}")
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
            acquireReadyModelLocked()
              ?: error("ML Kit GenAI EmbeddingModel is unavailable on this device.")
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

  private suspend fun acquireReadyModelLocked(): EmbeddingModel? {
    close()
    val models = EmbeddingGeneration.getEmbeddingModels()
    val selected = selectPreferredModel(models)
    models.filter { it !== selected }.forEach { it.closeQuietly() }
    if (selected == null) return null

    var retained = false
    try {
      when (selected.checkStatus()) {
        FeatureStatus.AVAILABLE -> selected.warmup()
        FeatureStatus.DOWNLOADABLE,
        FeatureStatus.DOWNLOADING,
        -> {
          selected.download().collect()
          selected.warmup()
        }
        else -> return null
      }

      val supportedDimensions = selected.getMetadata()?.supportedOutputDimensions.orEmpty()
      val requestedDim =
        targetDimension.takeIf { supportedDimensions.size > 1 && it in supportedDimensions }
      val actualDimension = resolveActualDimension(selected, supportedDimensions, requestedDim)
      val modelSignature = selected.getModelSignature()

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
      return selected
    } catch (e: GenAiException) {
      throw translateGenAiException(e)
    } finally {
      if (!retained) {
        selected.closeQuietly()
      }
    }
  }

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
          sleep(retryMs)
        } else if (
          e.errorCode == GenAiException.ErrorCode.REQUEST_TOO_LARGE &&
          canShrinkAfterOverflow(budgetConfirmed, candidate.length, overflowAttempts)
        ) {
          overflowAttempts += 1
          candidate = truncateSurrogateSafe(candidate, (candidate.length * 3) / 4)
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
    } catch (_: GenAiException) {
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
