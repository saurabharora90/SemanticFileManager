package dev.bongballe.data.embedding

import androidx.annotation.VisibleForTesting
import java.util.Locale

/**
 * Deterministic, zero-dependency feature-hashing embedder (word unigrams + character 3-grams)
 * producing unit L2-normalized vectors. Intended strictly for JVM/unit tests and eval baselines;
 * production binds [MlKitGenAiEmbedder] directly and falls back to BM25 keyword-only search when
 * AICore is unavailable.
 */
@VisibleForTesting
class DeterministicHashEmbedder(val dimension: Int = DEFAULT_DIMENSION) : TextEmbedder {

  init {
    require(dimension >= 1) { "dimension must be positive (got $dimension)." }
  }

  private val descriptor = EmbedderDescriptor(
    modelSignature = "deterministic_hash_v1_$dimension",
    dimension = dimension,
  )

  override suspend fun resolveDescriptor(allowDownload: Boolean): EmbedderResolution =
    EmbedderResolution.Ready(descriptor)

  override suspend fun checkStatus(): EmbedderStatus = EmbedderStatus.Ready(descriptor)

  override suspend fun isAvailable(): Boolean = true

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
    val combined = if (!title.isNullOrBlank() && task == EmbeddingTask.RETRIEVAL_DOCUMENT) {
      "$title $text"
    } else {
      text
    }
    val vector = FloatArray(dimension)
    var sawFeature = false
    val tokens = TOKEN_REGEX.findAll(combined.lowercase(Locale.ROOT)).map { it.value }

    for (token in tokens) {
      sawFeature = true
      addFeature(vector, token, weight = 2.0f)
      if (token.length >= 3) {
        for (i in 0..token.length - 3) {
          addFeature(vector, token.substring(i, i + 3), weight = 0.5f)
        }
      }
    }
    if (!sawFeature) {
      vector[0] = 1.0f
      return vector
    }
    val normalized = VectorMath.l2Normalize(vector)
    if (normalized.all { it == 0f }) {
      normalized[0] = 1.0f
    }
    return normalized
  }

  private fun addFeature(vector: FloatArray, feature: String, weight: Float) {
    val hash = fnv1a32(feature)
    val bucket = (hash and Int.MAX_VALUE) % dimension
    val sign = if ((hash ushr 31) == 0) 1f else -1f
    vector[bucket] += sign * weight
  }

  private fun fnv1a32(value: String): Int {
    var hash = FNV_OFFSET_BASIS
    for (ch in value) {
      hash = hash xor ch.code
      hash *= FNV_PRIME
    }
    return hash
  }

  companion object {
    const val DEFAULT_DIMENSION = 256
    private const val FNV_OFFSET_BASIS = 0x811c9dc5.toInt()
    private const val FNV_PRIME = 0x01000193
    private val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]{2,}")
  }
}
