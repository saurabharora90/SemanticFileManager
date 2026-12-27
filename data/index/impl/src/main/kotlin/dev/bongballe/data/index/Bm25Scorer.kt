package dev.bongballe.data.index

import java.util.Locale
import kotlin.math.ln

/**
 * Stopword-filtered Okapi BM25 scorer with saturating `score / (score + SATURATION)` normalization
 * so single weak/stopword matches cannot inflate to 1.0 across a candidate set.
 */
internal object Bm25Scorer {
  private const val K1 = 1.5
  private const val B = 0.75
  private const val SATURATION = 2.0
  private val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]{2,}")
  private val STOPWORDS = setOf(
    "the", "and", "for", "with", "from", "this", "that", "your", "have", "are",
    "was", "were", "will", "not", "but", "all", "can", "has", "had", "its",
    "into", "than", "then", "them", "they", "their", "our", "out", "you",
  )

  fun scoreNormalized(query: String, documents: List<String>): FloatArray {
    if (documents.isEmpty()) return FloatArray(0)
    val queryTerms = tokenize(query).distinct()
    if (queryTerms.isEmpty()) return FloatArray(documents.size)

    val tokenizedDocs = documents.map(::tokenize)
    val avgDocLen = tokenizedDocs.sumOf { it.size }.toDouble() / documents.size.coerceAtLeast(1)
    if (avgDocLen == 0.0) return FloatArray(documents.size)

    val docFreqs = HashMap<String, Int>(queryTerms.size)
    for (term in queryTerms) {
      var df = 0
      for (tokens in tokenizedDocs) {
        if (term in tokens) df++
      }
      docFreqs[term] = df
    }

    val n = documents.size.toDouble()
    return FloatArray(documents.size) { idx ->
      val tokens = tokenizedDocs[idx]
      if (tokens.isEmpty()) {
        0f
      } else {
        val tfMap = HashMap<String, Int>()
        for (token in tokens) {
          tfMap[token] = (tfMap[token] ?: 0) + 1
        }
        var raw = 0.0
        for (term in queryTerms) {
          val tf = tfMap[term] ?: 0
          if (tf > 0) {
            val df = docFreqs[term] ?: 0
            val idf = ln((n - df + 0.5) / (df + 0.5) + 1.0)
            val denom = tf + K1 * (1.0 - B + B * (tokens.size / avgDocLen))
            raw += idf * ((tf * (K1 + 1.0)) / denom)
          }
        }
        if (raw <= 0.0) 0f else (raw / (raw + SATURATION)).toFloat().coerceIn(0f, 1f)
      }
    }
  }

  private fun tokenize(text: String): List<String> =
    TOKEN_REGEX.findAll(text.lowercase(Locale.US))
      .map { it.value }
      .filter { it !in STOPWORDS }
      .toList()
}
