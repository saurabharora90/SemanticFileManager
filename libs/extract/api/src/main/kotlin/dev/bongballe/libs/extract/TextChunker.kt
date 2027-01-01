package dev.bongballe.libs.extract

import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.Inject

/**
 * Splits extracted [DocumentPage]s into overlapping, UTF-16 surrogate-safe [DocumentChunk]s sized
 * for on-device embedding models.
 */
@Inject
class TextChunker {

  fun chunk(
    documentId: DocumentId,
    pages: List<DocumentPage>,
    maxChars: Int = DEFAULT_MAX_CHARS,
    overlapChars: Int = DEFAULT_OVERLAP_CHARS,
  ): List<DocumentChunk> {
    require(maxChars >= 2) { "maxChars must be >= 2 to preserve surrogate pairs (got $maxChars)." }
    require(overlapChars in 0 until maxChars) {
      "overlapChars ($overlapChars) must be in 0..${maxChars - 1}."
    }

    val chunks = mutableListOf<DocumentChunk>()
    var nextChunkIndex = 0

    for (page in pages) {
      val normalized = page.text.trim()
      if (normalized.isEmpty()) continue

      for (slice in sliceText(normalized, maxChars, overlapChars)) {
        chunks.add(
          DocumentChunk(
            documentId = documentId,
            pageNumber = page.pageNumber,
            chunkIndex = nextChunkIndex++,
            text = slice,
          ),
        )
      }
    }
    return chunks
  }

  private fun sliceText(text: String, maxChars: Int, overlapChars: Int): List<String> {
    if (text.length <= maxChars) return listOf(text)

    val result = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
      val tentativeEnd = minOf(start + maxChars, text.length)
      val end = if (tentativeEnd == text.length) {
        text.length
      } else {
        findSplitIndex(text, start, tentativeEnd)
      }

      val slice = text.substring(start, end).trim()
      if (slice.isNotEmpty()) {
        result.add(slice)
      }
      if (end >= text.length) break

      val rawNextStart = maxOf(end - overlapChars, start + 1)
      start = advanceToWordStart(text, adjustForSurrogateStart(text, rawNextStart), end)
    }
    return result
  }

  /**
   * Advances [index] past any partial word so overlapping chunks start on clean word boundaries
   * instead of truncated mid-word fragments, while preserving overlap on spaceless scripts (CJK,
   * Thai) or long tokens by falling back to [index] when no whitespace appears within half the
   * remaining window.
   */
  private fun advanceToWordStart(text: String, index: Int, limit: Int): Int {
    var cursor = index
    if (cursor > 0 && cursor < limit && !text[cursor - 1].isWhitespace() && !text[cursor].isWhitespace()) {
      val maxSkip = minOf(limit, index + maxOf(1, (limit - index) / 2))
      while (cursor < maxSkip && !text[cursor].isWhitespace()) {
        cursor++
      }
      if (cursor >= maxSkip && (cursor >= text.length || !text[cursor].isWhitespace())) {
        return index
      }
    }
    while (cursor < text.length && text[cursor].isWhitespace()) {
      cursor++
    }
    return if (cursor >= text.length) index else cursor
  }

  private fun findSplitIndex(text: String, start: Int, maxEnd: Int): Int {
    val safeMaxEnd = adjustForSurrogateEnd(text, start, maxEnd)
    val minPreferred = start + (safeMaxEnd - start) / 2

    val paragraphBreak = text.lastIndexOf("\n\n", safeMaxEnd - 1)
    if (paragraphBreak >= minPreferred) return paragraphBreak

    val lineBreak = text.lastIndexOf('\n', safeMaxEnd - 1)
    if (lineBreak >= minPreferred) return lineBreak

    val sentenceBreak = findLastSentenceBreak(text, minPreferred, safeMaxEnd)
    if (sentenceBreak > minPreferred) return sentenceBreak

    for (i in safeMaxEnd - 1 downTo minPreferred) {
      if (text[i].isWhitespace()) return i
    }

    return safeMaxEnd
  }

  private fun findLastSentenceBreak(text: String, minPreferred: Int, maxEnd: Int): Int {
    for (i in maxEnd - 1 downTo minPreferred) {
      val ch = text[i]
      if (ch in CJK_SENTENCE_ENDINGS) {
        return i + 1
      }
      if (i > minPreferred && ch.isWhitespace() && text[i - 1] in SENTENCE_ENDINGS) {
        return i
      }
    }
    return -1
  }

  private fun adjustForSurrogateEnd(text: String, start: Int, end: Int): Int {
    if (end <= start || end >= text.length) return end
    return if (Character.isHighSurrogate(text[end - 1]) && end - 1 > start) {
      end - 1
    } else {
      end
    }
  }

  private fun adjustForSurrogateStart(text: String, index: Int): Int {
    if (index <= 0 || index >= text.length) return index
    return if (Character.isLowSurrogate(text[index])) index + 1 else index
  }

  companion object {
    const val DEFAULT_MAX_CHARS = 800
    const val DEFAULT_OVERLAP_CHARS = 120
    private val SENTENCE_ENDINGS = charArrayOf('.', '?', '!')
    private val CJK_SENTENCE_ENDINGS = charArrayOf('。', '！', '？')
  }
}
