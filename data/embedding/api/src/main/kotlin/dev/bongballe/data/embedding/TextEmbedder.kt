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
 * Outcome of resolving the on-device embedding backend. Separating [Unavailable] (permanent
 * incompatibility) from [TransientError] prevents callers from wiping an existing vector index
 * during temporary AICore disconnects, `BUSY` responses, or deferred model downloads.
 */
sealed interface EmbedderResolution {
  data class Ready(val descriptor: EmbedderDescriptor) : EmbedderResolution
  data object Unavailable : EmbedderResolution
  data class TransientError(val cause: Throwable? = null) : EmbedderResolution
}

/**
 * Thrown by indexers when an existing vector index encounters a [EmbedderResolution.TransientError],
 * signaling background workers to retry with backoff without clearing persisted vectors or user state.
 */
class EmbedderTransientException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Thrown when an on-device embedding backend hits a transient battery/quota limit (such as
 * AICore `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`), signaling `IndexWorker` to pause and reschedule
 * rather than silently mixing incompatible vector spaces.
 */
class EmbeddingQuotaExceededException(message: String, val retryDelayMillis: Long, cause: Throwable? = null) :
  RuntimeException(message, cause)

/**
 * Read-only availability snapshot of the on-device embedding backend for UI inspection. Unlike
 * [TextEmbedder.resolveDescriptor], probing status never triggers model downloads, `warmup()`,
 * or inference.
 */
sealed interface EmbedderStatus {
  data class Ready(val descriptor: EmbedderDescriptor) : EmbedderStatus
  data object DownloadPending : EmbedderStatus
  data object Downloading : EmbedderStatus
  data object Unavailable : EmbedderStatus
  data object QuotaExceeded : EmbedderStatus
  data class TransientError(val cause: Throwable? = null) : EmbedderStatus
}

interface TextEmbedder {
  /**
   * Resolves the active embedding backend. Callers that persist vectors must pass
   * `allowDownload = true` and inspect the [EmbedderResolution] before reading or modifying index
   * fingerprints. Interactive query callers should pass `allowDownload = false` so queries never
   * block on model downloads.
   */
  suspend fun resolveDescriptor(allowDownload: Boolean = true): EmbedderResolution

  /**
   * Lightweight read-only status probe that inspects backend availability and metadata without
   * triggering model downloads, `warmup()`, or inference.
   */
  suspend fun checkStatus(): EmbedderStatus = try {
    when (val resolution = resolveDescriptor(allowDownload = false)) {
      is EmbedderResolution.Ready -> EmbedderStatus.Ready(resolution.descriptor)
      EmbedderResolution.Unavailable -> EmbedderStatus.Unavailable
      is EmbedderResolution.TransientError -> EmbedderStatus.TransientError(resolution.cause)
    }
  } catch (_: EmbeddingQuotaExceededException) {
    EmbedderStatus.QuotaExceeded
  }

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
