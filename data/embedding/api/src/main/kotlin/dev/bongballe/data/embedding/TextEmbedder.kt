package dev.bongballe.data.embedding

enum class EmbeddingTask {
  RETRIEVAL_DOCUMENT,
  RETRIEVAL_QUERY,
  SIMILARITY,
  CLUSTERING,
}

/**
 * Resolved vector-space identity persisted in `IndexFingerprint` before any indexing starts,
 * guaranteeing that fingerprint comparison and chunk embedding always use the same backend.
 */
data class EmbedderDescriptor(val modelSignature: String, val dimension: Int) {
  init {
    require(modelSignature.isNotBlank()) { "modelSignature must not be blank." }
    require(dimension >= 1) { "dimension must be positive (got $dimension)." }
  }
}

/**
 * Thrown when an on-device embedding backend hits a transient battery/quota limit (such as
 * AICore `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`), signaling `IndexWorker` to pause and reschedule
 * rather than silently mixing incompatible vector spaces.
 */
class EmbeddingQuotaExceededException(message: String, val retryDelayMillis: Long, cause: Throwable? = null) :
  RuntimeException(message, cause)

interface TextEmbedder {
  /**
   * Resolves the active embedding backend and returns its [EmbedderDescriptor]. Callers that
   * persist vectors must resolve this descriptor before reading or writing index fingerprints.
   */
  suspend fun resolveDescriptor(): EmbedderDescriptor

  /** Lightweight availability check without triggering blocking model downloads. */
  suspend fun isAvailable(): Boolean

  /**
   * Produces an L2-normalized embedding vector of length [EmbedderDescriptor.dimension] for [text].
   * [title] is used by asymmetric document models (such as EmbeddingGemma) when [task] is
   * [EmbeddingTask.RETRIEVAL_DOCUMENT].
   */
  suspend fun embed(
    text: String,
    task: EmbeddingTask,
    title: String? = null,
  ): FloatArray
}
