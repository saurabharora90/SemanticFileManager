package dev.bongballe.data.embedding

import androidx.annotation.VisibleForTesting

enum class EmbeddingTask {
  RETRIEVAL_DOCUMENT,
  RETRIEVAL_QUERY,
  SIMILARITY,
  CLUSTERING,
}

interface TextEmbedder {
  /** Stable model identifier persisted in `IndexFingerprint` to detect vector-space drift. */
  val modelSignature: String

  /** Fixed length of every vector returned by [embed]. */
  val dimension: Int

  suspend fun isAvailable(): Boolean

  /**
   * Produces an L2-normalized embedding vector of length [dimension] for [text].
   * [title] is used by asymmetric document models (such as EmbeddingGemma) when [task] is
   * [EmbeddingTask.RETRIEVAL_DOCUMENT].
   */
  suspend fun embed(
    text: String,
    task: EmbeddingTask,
    title: String? = null,
  ): FloatArray

  companion object {
    @VisibleForTesting
    fun deterministicHash(dimension: Int = DeterministicHashEmbedder.DEFAULT_DIMENSION): TextEmbedder =
      DeterministicHashEmbedder(dimension = dimension)
  }
}
