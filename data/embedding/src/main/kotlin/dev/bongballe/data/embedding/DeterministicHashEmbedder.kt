package dev.bongballe.data.embedding

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.util.Locale

/**
 * Deterministic, zero-dependency feature-hashing embedder (word unigrams + character 3-grams)
 * producing L2-normalized vectors. Used for deterministic JVM tests and as the interim binding
 * until the EmbeddingGemma backend (LiteRT or ML Kit GenAI Embeddings) is wired after the spike.
 */
@ContributesBinding(AppScope::class)
@Inject
internal class DeterministicHashEmbedder(override val dimension: Int = DEFAULT_DIMENSION) : TextEmbedder {

  override val modelSignature: String = "deterministic_hash_v1_$dimension"

  override suspend fun isAvailable(): Boolean = true

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
    val combined = if (!title.isNullOrBlank() && task == EmbeddingTask.RETRIEVAL_DOCUMENT) {
      "$title $text"
    } else {
      text
    }
    val vector = FloatArray(dimension)
    val tokens = TOKEN_REGEX.findAll(combined.lowercase(Locale.US)).map { it.value }

    for (token in tokens) {
      addFeature(vector, token, weight = 2.0f)
      if (token.length >= 3) {
        for (i in 0..token.length - 3) {
          addFeature(vector, token.substring(i, i + 3), weight = 0.5f)
        }
      }
    }
    return VectorMath.l2Normalize(vector)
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
