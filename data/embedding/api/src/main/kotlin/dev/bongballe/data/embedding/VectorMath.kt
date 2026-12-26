package dev.bongballe.data.embedding

import kotlin.math.sqrt

object VectorMath {
  fun l2Normalize(vector: FloatArray): FloatArray {
    var sumSquares = 0.0
    for (v in vector) {
      sumSquares += v.toDouble() * v.toDouble()
    }
    if (sumSquares == 0.0 || !sumSquares.isFinite()) return vector.copyOf()
    val norm = sqrt(sumSquares).toFloat()
    if (norm == 0f || !norm.isFinite()) return vector.copyOf()
    return FloatArray(vector.size) { i -> vector[i] / norm }
  }

  fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    require(a.size == b.size) { "Vector dimensions must match (${a.size} vs ${b.size})." }
    var dot = 0.0
    var normA = 0.0
    var normB = 0.0
    for (i in a.indices) {
      val av = a[i].toDouble()
      val bv = b[i].toDouble()
      dot += av * bv
      normA += av * av
      normB += bv * bv
    }
    if (normA == 0.0 || normB == 0.0) return 0f
    val denom = sqrt(normA) * sqrt(normB)
    if (denom == 0.0 || !denom.isFinite()) return 0f
    return (dot / denom).toFloat().coerceIn(-1f, 1f)
  }

  fun meanNormalized(vectors: List<FloatArray>): FloatArray {
    require(vectors.isNotEmpty()) { "vectors must not be empty." }
    val dim = vectors.first().size
    val sum = FloatArray(dim)
    for (vec in vectors) {
      require(vec.size == dim) { "All vectors must have dimension $dim (got ${vec.size})." }
      for (i in 0 until dim) {
        sum[i] += vec[i]
      }
    }
    return l2Normalize(sum)
  }
}
