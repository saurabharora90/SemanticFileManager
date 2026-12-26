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
import dev.zacsweers.metro.Inject
import java.io.Closeable
import java.time.Duration
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * On-device EmbeddingGemma implementation backed by ML Kit GenAI Embeddings (`genai-embedding`)
 * running over AICore.
 *
 * Follows ML Kit GenAI lifecycle and safety guidelines:
 * - Closes all unselected `EmbeddingModel` handles immediately after discovery.
 * - Uses `TaskConfig` without manual text prefixes.
 * - Requests MRL truncation to [TARGET_MRL_DIMENSION] only when `supportedOutputDimensions` advertises it.
 * - Pre-checks token budget via `countTokens()` with `NOT_SUPPORTED` and `REQUEST_TOO_LARGE`
 *   UTF-16 surrogate-safe backoff.
 * - Respects `BUSY` retry delays and never spin-retries `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`.
 */
@Inject
internal class MlKitGenAiEmbedder :
  TextEmbedder,
  Closeable {

  private val mutex = Mutex()
  private var activeModel: EmbeddingModel? = null
  private var requestedOutputDimension: Int? = null
  private var resolvedDimension: Int = TARGET_MRL_DIMENSION
  private var resolvedSignature: String = UNINITIALIZED_SIGNATURE

  override val modelSignature: String
    get() = resolvedSignature

  override val dimension: Int
    get() = resolvedDimension

  override suspend fun isAvailable(): Boolean = mutex.withLock {
    ensureReadyModelLocked() != null
  }

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
    val model = mutex.withLock { ensureReadyModelLocked() }
      ?: error("ML Kit GenAI Embedding model is unavailable on this device.")
    val taskConfig = toTaskConfig(task, title)
    val result = embedWithBackoff(
      model = model,
      rawText = text,
      taskConfig = taskConfig,
      outputDimension = requestedOutputDimension,
    )
    resolvedDimension = result.embedding.vector.size
    resolvedSignature = formatSignature(result.modelSignature, resolvedDimension)
    return VectorMath.l2Normalize(result.embedding.vector)
  }

  override fun close() {
    activeModel?.close()
    activeModel = null
  }

  private suspend fun ensureReadyModelLocked(): EmbeddingModel? {
    val current = activeModel
    if (current != null) {
      if (!current.isDeprecated()) {
        return current
      }
      current.close()
      activeModel = null
    }

    val models = try {
      EmbeddingGeneration.getEmbeddingModels()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      return null
    }

    val selected = selectPreferredModel(models)
    models.filter { it !== selected }.forEach { it.close() }
    if (selected == null) return null

    return try {
      when (selected.checkStatus()) {
        FeatureStatus.AVAILABLE -> selected.warmup()
        FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
          selected.download().collect()
          selected.warmup()
        }
        else -> {
          selected.close()
          return null
        }
      }
      val supported = selected.getMetadata()?.supportedOutputDimensions.orEmpty()
      val mrlDim = chooseMrlDimension(supported, TARGET_MRL_DIMENSION)
      requestedOutputDimension = mrlDim
      resolvedDimension = mrlDim ?: supported.maxOrNull() ?: DEFAULT_FULL_DIMENSION
      resolvedSignature = formatSignature(selected.getModelSignature(), resolvedDimension)
      activeModel = selected
      selected
    } catch (e: CancellationException) {
      selected.close()
      throw e
    } catch (_: Throwable) {
      selected.close()
      null
    }
  }

  private suspend fun embedWithBackoff(
    model: EmbeddingModel,
    rawText: String,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): EmbeddingResult {
    val rawLimit = model.getTokenLimit()
    val hasNoLimit = rawLimit == Int.MAX_VALUE
    val limit = rawLimit.takeIf { it > 0 && !hasNoLimit } ?: DEFAULT_TOKEN_LIMIT
    val initialCandidate = if (hasNoLimit) {
      rawText.trim()
    } else {
      truncateSurrogateSafe(rawText.trim(), limit * CHARS_PER_TOKEN_ESTIMATE)
    }

    val (fittedText, budgetConfirmed) = if (hasNoLimit) {
      initialCandidate to false
    } else {
      fitToTokenBudget(model, initialCandidate, limit, taskConfig, outputDimension)
    }

    return runWithRetries(model, fittedText, budgetConfirmed, taskConfig, outputDimension)
  }

  private suspend fun runWithRetries(
    model: EmbeddingModel,
    initialText: String,
    budgetConfirmed: Boolean,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): EmbeddingResult {
    var candidate = initialText
    var busyAttempts = 0
    repeat(MAX_TRUNCATION_RETRIES) {
      try {
        return model.generateEmbedding(buildRequest(candidate, taskConfig, outputDimension))
      } catch (e: GenAiException) {
        if (
          e.errorCode == GenAiException.ErrorCode.REQUEST_TOO_LARGE &&
          !budgetConfirmed &&
          candidate.length > MIN_TRUNCATED_CHARS
        ) {
          candidate = truncateSurrogateSafe(candidate, (candidate.length * 3) / 4)
        } else if (e.errorCode == GenAiException.ErrorCode.BUSY && busyAttempts < MAX_BUSY_RETRIES) {
          delay(computeBusyDelayMs(e.retryDelay, busyAttempts))
          busyAttempts++
        } else {
          throw e
        }
      }
    }
    return model.generateEmbedding(buildRequest(candidate, taskConfig, outputDimension))
  }

  private suspend fun fitToTokenBudget(
    model: EmbeddingModel,
    initialText: String,
    limit: Int,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): Pair<String, Boolean> {
    var candidate = initialText
    var keepChecking = true
    var budgetConfirmed = false
    while (keepChecking && candidate.length > MIN_TRUNCATED_CHARS) {
      when (checkTokenBudget(model, buildRequest(candidate, taskConfig, outputDimension), limit)) {
        TokenBudgetStatus.FITS -> {
          budgetConfirmed = true
          keepChecking = false
        }
        TokenBudgetStatus.UNSUPPORTED -> {
          keepChecking = false
        }
        TokenBudgetStatus.OVER_LIMIT -> {
          candidate = truncateSurrogateSafe(candidate, (candidate.length * 3) / 4)
        }
      }
    }
    return candidate to budgetConfirmed
  }

  private suspend fun checkTokenBudget(
    model: EmbeddingModel,
    request: EmbeddingRequest,
    limit: Int,
  ): TokenBudgetStatus = try {
    if (model.countTokens(request).totalTokens <= limit) {
      TokenBudgetStatus.FITS
    } else {
      TokenBudgetStatus.OVER_LIMIT
    }
  } catch (e: GenAiException) {
    if (e.errorCode == GenAiException.ErrorCode.NOT_SUPPORTED) {
      TokenBudgetStatus.UNSUPPORTED
    } else {
      throw e
    }
  }

  private fun buildRequest(
    value: String,
    taskConfig: TaskConfig,
    outputDimension: Int?,
  ): EmbeddingRequest =
    EmbeddingRequest.Builder(Content(listOf(TextPart(value))))
      .setTaskConfig(taskConfig)
      .setOutputDimension(outputDimension)
      .build()

  private suspend fun selectPreferredModel(models: List<EmbeddingModel>): EmbeddingModel? =
    PREFERRED_SIGNATURES.firstNotNullOfOrNull { target ->
      models.firstOrNull { target in it.getModelSignature() }
    } ?: models.firstOrNull()

  private enum class TokenBudgetStatus {
    FITS,
    OVER_LIMIT,
    UNSUPPORTED,
  }

  internal companion object {
    const val TARGET_MRL_DIMENSION = 256
    private const val DEFAULT_FULL_DIMENSION = 768
    private const val DEFAULT_TOKEN_LIMIT = 256
    private const val CHARS_PER_TOKEN_ESTIMATE = 4
    private const val MIN_TRUNCATED_CHARS = 32
    private const val MAX_TRUNCATION_RETRIES = 4
    private const val MAX_BUSY_RETRIES = 3
    private const val BASE_BUSY_DELAY_MS = 250L
    private const val UNINITIALIZED_SIGNATURE = "mlkit_genai_uninitialized"
    private val PREFERRED_SIGNATURES = listOf("embedding_gemma_v2", "embedding_gemma_v1")

    fun chooseMrlDimension(supportedDimensions: List<Int>, targetDimension: Int): Int? =
      targetDimension.takeIf { supportedDimensions.size > 1 && it in supportedDimensions }

    fun formatSignature(rawModelSignature: String, actualDimension: Int): String =
      "${rawModelSignature}_d$actualDimension"

    fun toTaskConfig(task: EmbeddingTask, title: String?): TaskConfig = when (task) {
      EmbeddingTask.RETRIEVAL_DOCUMENT -> TaskConfig.RetrievalDocument(title = title)
      EmbeddingTask.RETRIEVAL_QUERY -> TaskConfig.RetrievalQuery()
      EmbeddingTask.SIMILARITY -> TaskConfig.SemanticSimilarity()
      EmbeddingTask.CLUSTERING -> TaskConfig.Clustering()
    }

    fun truncateSurrogateSafe(text: String, maxChars: Int): String {
      if (text.length <= maxChars) return text
      var end = maxChars.coerceAtLeast(0)
      if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
        end -= 1
      }
      return text.substring(0, end).trimEnd()
    }

    fun computeBusyDelayMs(retryDelay: Duration, attempt: Int): Long {
      val explicitMs = retryDelay.toMillis()
      if (explicitMs > 0L) return explicitMs
      return BASE_BUSY_DELAY_MS shl attempt.coerceIn(0, 4)
    }
  }
}
