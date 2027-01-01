package dev.bongballe.data.index

import java.util.Locale
import kotlin.math.ln

/**
 * Stopword-filtered Okapi BM25 scorer using single-pass Unicode scanning into a reused `IntArray`
 * (avoiding per-chunk regex, token-list, and map allocations) with saturating
 * `score / (score + SATURATION)` normalization.
 */
internal object Bm25Scorer {
  private const val K1 = 1.5
  private const val B = 0.75
  private const val SATURATION = 2.0
  private const val MIN_TOKEN_LENGTH = 2
  private val STOPWORDS = setOf(
    "the", "and", "for", "with", "from", "this", "that", "your", "have", "are",
    "was", "were", "will", "not", "but", "all", "can", "has", "had", "its",
    "into", "than", "then", "them", "they", "their", "our", "out", "you",
  )

  /** Extracts distinct lowercase Unicode query terms suitable for pre-filtering and BM25 scoring. */
  fun extractQueryTerms(query: String): List<String> {
    val rawTerms = LinkedHashSet<String>()
    forEachToken(query) { token -> rawTerms.add(token) }
    if (rawTerms.isEmpty()) return emptyList()
    val filtered = rawTerms.filter { it !in STOPWORDS }
    return filtered.ifEmpty { rawTerms.toList() }
  }

  fun scoreNormalized(
    query: String,
    documents: List<String>,
    totalCorpusDocs: Int = documents.size,
  ): FloatArray {
    if (documents.isEmpty()) return FloatArray(0)
    val rawTerms = LinkedHashSet<String>()
    forEachToken(query) { token -> rawTerms.add(token) }
    if (rawTerms.isEmpty()) return FloatArray(documents.size)

    val filtered = rawTerms.filter { it !in STOPWORDS }
    val allQueryStopwords = filtered.isEmpty()
    val queryTerms = if (allQueryStopwords) rawTerms.toList() else filtered
    val termIndex = HashMap<String, Int>(queryTerms.size)
    queryTerms.forEachIndexed { idx, term -> termIndex[term] = idx }

    val termCount = queryTerms.size
    val docTermCounts = Array(documents.size) { IntArray(termCount) }
    val docLengths = IntArray(documents.size)
    val docFreqs = IntArray(termCount)
    var totalTokens = 0L

    for (docIdx in documents.indices) {
      val counts = docTermCounts[docIdx]
      var len = 0
      forEachToken(documents[docIdx]) { token ->
        if (allQueryStopwords || token !in STOPWORDS) {
          len++
          val qIdx = termIndex[token]
          if (qIdx != null) {
            if (counts[qIdx] == 0) {
              docFreqs[qIdx]++
            }
            counts[qIdx]++
          }
        }
      }
      docLengths[docIdx] = len
      totalTokens += len
    }

    val avgDocLen = totalTokens.toDouble() / documents.size.coerceAtLeast(1)
    if (avgDocLen == 0.0) return FloatArray(documents.size)

    val corpusN = maxOf(totalCorpusDocs, documents.size).toDouble()
    val idfValues = DoubleArray(termCount) { qIdx ->
      val df = docFreqs[qIdx].toDouble()
      maxOf(ln((corpusN - df + 0.5) / (df + 0.5) + 1.0), MIN_IDF)
    }

    return FloatArray(documents.size) { docIdx ->
      val len = docLengths[docIdx]
      if (len == 0) {
        0f
      } else {
        val counts = docTermCounts[docIdx]
        val lengthNorm = K1 * (1.0 - B + B * (len / avgDocLen))
        var raw = 0.0
        for (qIdx in 0 until termCount) {
          val tf = counts[qIdx]
          if (tf > 0) {
            raw += idfValues[qIdx] * ((tf * (K1 + 1.0)) / (tf + lengthNorm))
          }
        }
        if (raw <= 0.0) 0f else (raw / (raw + SATURATION)).toFloat().coerceIn(0f, 1f)
      }
    }
  }

  private const val MIN_IDF = 0.5

  private fun isCjkCodePoint(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    -> true
    else -> false
  }

  private inline fun forEachToken(text: String, consumer: (String) -> Unit) {
    val n = text.length
    var i = 0
    while (i < n) {
      val cp = text.codePointAt(i)
      when {
        isCjkCodePoint(cp) -> {
          val runStart = i
          val offsets = mutableListOf<Int>()
          while (i < n) {
            val nextCp = text.codePointAt(i)
            if (!isCjkCodePoint(nextCp)) break
            offsets.add(i)
            i += Character.charCount(nextCp)
          }
          offsets.add(i)
          val count = offsets.size - 1
          for (j in 0 until count) {
            consumer(text.substring(offsets[j], offsets[j + 1]))
            if (j + 1 < count) {
              consumer(text.substring(offsets[j], offsets[j + 2]))
            }
          }
          if (count == 0 && i > runStart) {
            consumer(text.substring(runStart, i))
          }
        }
        Character.isLetterOrDigit(cp) -> {
          val start = i
          var hasHyphen = false
          var hasShortSegment = false
          var segStart = i
          i += Character.charCount(cp)
          var scanning = true
          while (scanning && i < n) {
            val nextCp = text.codePointAt(i)
            when {
              isCjkCodePoint(nextCp) -> scanning = false
              Character.isLetterOrDigit(nextCp) -> i += Character.charCount(nextCp)
              nextCp == '-'.code && i + 1 < n -> {
                val afterHyphen = text.codePointAt(i + 1)
                if (!isCjkCodePoint(afterHyphen) && Character.isLetterOrDigit(afterHyphen)) {
                  if (text.codePointCount(segStart, i) < MIN_TOKEN_LENGTH) {
                    hasShortSegment = true
                  }
                  hasHyphen = true
                  i++
                  segStart = i
                } else {
                  scanning = false
                }
              }
              else -> scanning = false
            }
          }
          if (hasHyphen) {
            if (text.codePointCount(segStart, i) < MIN_TOKEN_LENGTH) {
              hasShortSegment = true
            }
            if (hasShortSegment) {
              if (i - start >= MIN_TOKEN_LENGTH) {
                consumer(text.substring(start, i).lowercase(Locale.ROOT))
              }
            } else {
              var s = start
              var p = start
              while (p <= i) {
                if (p == i || text[p] == '-') {
                  if (p - s >= MIN_TOKEN_LENGTH) {
                    consumer(text.substring(s, p).lowercase(Locale.ROOT))
                  }
                  s = p + 1
                }
                p++
              }
            }
          } else if (i - start >= MIN_TOKEN_LENGTH) {
            consumer(text.substring(start, i).lowercase(Locale.ROOT))
          }
        }
        else -> i += Character.charCount(cp)
      }
    }
  }
}
