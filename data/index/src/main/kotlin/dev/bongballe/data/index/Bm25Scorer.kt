package dev.bongballe.data.index

import java.util.Locale
import kotlin.math.ln

/**
 * Standard Okapi BM25 scorer over tokenized text chunks for hybrid semantic + keyword retrieval.
 */
internal object Bm25Scorer {
  private const val K1 = 1.5
  private const val B = 0.75
  private val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]{2,}")

  fun tokenize(text: String): List<String> =
    TOKEN_REGEX.findAll(text.lowercase(Locale.US)).map { it.value }.toList()

  /**
   * Returns a normalized `[0f, 1f]` BM25 score per chunk index matching [query].
   */
  fun scoreNormalized(query: String, documents: List<String>): FloatArray {
    if (documents.isEmpty()) return FloatArray(0)
    val queryTerms = tokenize(query).distinct()
    if (queryTerms.isEmpty()) return FloatArray(documents.size)

    val tokenizedDocs = documents.map(::tokenize)
    val docCount = tokenizedDocs.size
    val avgDocLength = tokenizedDocs.sumOf { it.size }.toDouble() / docCount.coerceAtLeast(1)
    if (avgDocLength == 0.0) return FloatArray(documents.size)

    val docFreq = HashMap<String, Int>()
    for (tokens in tokenizedDocs) {
      for (term in tokens.toSet()) {
        docFreq[term] = (docFreq[term] ?: 0) + 1
      }
    }

    val rawScores = DoubleArray(docCount)
    var maxScore = 0.0

    for (i in tokenizedDocs.indices) {
      val tokens = tokenizedDocs[i]
      if (tokens.isEmpty()) continue
      val termFreqs = HashMap<String, Int>()
      for (t in tokens) {
        termFreqs[t] = (termFreqs[t] ?: 0) + 1
      }
      val docLen = tokens.size.toDouble()
      var score = 0.0
      for (term in queryTerms) {
        val tf = termFreqs[term]
        val df = docFreq[term]
        if (tf != null && df != null) {
          val idf = ln(((docCount - df + 0.5) / (df + 0.5)) + 1.0)
          val numerator = tf * (K1 + 1.0)
          val denominator = tf + K1 * (1.0 - B + B * (docLen / avgDocLength))
          score += idf * (numerator / denominator)
        }
      }
      rawScores[i] = score
      if (score > maxScore) maxScore = score
    }

    if (maxScore <= 0.0) return FloatArray(docCount)
    return FloatArray(docCount) { i -> (rawScores[i] / maxScore).toFloat().coerceIn(0f, 1f) }
  }
}
