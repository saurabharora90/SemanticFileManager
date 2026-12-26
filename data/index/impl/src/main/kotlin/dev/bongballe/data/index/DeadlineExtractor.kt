package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Deterministic deadline extractor that scans cue-anchored sentences (due, expires, renews,
 * deadline, etc.) with abbreviation- and decimal-aware sentence splitting so `"Jan. 15, 2027"`
 * and `"$84.20"` are never broken.
 */
internal class DeadlineExtractor {

  fun extract(
    documentId: DocumentId,
    displayName: String,
    pages: List<DocumentPage>,
    nowEpochMillis: Long,
  ): List<Insight.Deadline> {
    val results = mutableListOf<Insight.Deadline>()
    val seenKeys = mutableSetOf<String>()
    val docTitle = displayName.substringBeforeLast('.')

    for (page in pages) {
      val sentences = splitSentences(page.text)
      for (sentence in sentences) {
        val trimmed = sentence.trim()
        val hasCue = trimmed.length >= MIN_SENTENCE_LEN && CUE_REGEX.containsMatchIn(trimmed)
        if (hasCue && !NEGATION_REGEX.containsMatchIn(trimmed)) {
          for (isoDate in extractDates(trimmed)) {
            val dedupeKey = "${documentId.relativePath}|$isoDate"
            if (seenKeys.add(dedupeKey)) {
              results.add(
                Insight.Deadline(
                  id = InsightId("deadline:${documentId.relativePath}:$isoDate"),
                  status = InsightStatus.NEW,
                  documentIds = listOf(documentId),
                  createdAtEpochMillis = nowEpochMillis,
                  title = buildTitle(docTitle, trimmed),
                  dueDateIso = isoDate,
                  contextSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                  pageNumber = page.pageNumber,
                ),
              )
            }
          }
        }
      }
    }
    return results
  }

  internal fun splitSentences(text: String): List<String> {
    val results = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < text.length) {
      val ch = text[i]
      if (ch == '\n' || ch == ';') {
        flushSentence(current, results)
      } else if ((ch == '.' || ch == '!' || ch == '?') && isSentenceBoundary(text, i)) {
        current.append(ch)
        flushSentence(current, results)
      } else {
        current.append(ch)
      }
      i++
    }
    flushSentence(current, results)
    return results
  }

  private fun isSentenceBoundary(text: String, index: Int): Boolean {
    val ch = text[index]
    if (ch != '.') return true
    val next = text.getOrNull(index + 1)
    // Decimal numbers like $84.20 or 3.5 -> not a sentence boundary.
    if (next != null && next.isDigit()) return false
    // Must be followed by whitespace or end of string.
    if (next != null && !next.isWhitespace()) return false
    // Check for month/common abbreviations like "Jan.", "Feb.", "No.", "Dr.".
    var wordStart = index - 1
    while (wordStart >= 0 && text[wordStart].isLetter()) {
      wordStart--
    }
    val prevWord = text.substring(wordStart + 1, index).lowercase(Locale.US)
    return prevWord !in ABBREVIATIONS
  }

  private fun flushSentence(buffer: StringBuilder, out: MutableList<String>) {
    val s = buffer.toString().trim()
    if (s.isNotEmpty()) out.add(s)
    buffer.setLength(0)
  }

  private fun extractDates(sentence: String): List<String> {
    val found = LinkedHashSet<String>()
    for (match in ISO_DATE_REGEX.findAll(sentence)) {
      parseSafe(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
        ?.let { found.add(it) }
    }
    for (match in NAMED_MONTH_REGEX.findAll(sentence)) {
      val month = MONTHS[match.groupValues[1].lowercase(Locale.US).trimEnd('.')] ?: 0
      val day = match.groupValues[2].toIntOrNull() ?: 0
      val year = match.groupValues[3].toIntOrNull() ?: 0
      if (month in 1..12) {
        parseSafe(year, month, day)?.let { found.add(it) }
      }
    }
    for (match in US_SLASH_DATE_REGEX.findAll(sentence)) {
      val month = match.groupValues[1].toIntOrNull() ?: 0
      val day = match.groupValues[2].toIntOrNull() ?: 0
      val year = match.groupValues[3].toIntOrNull() ?: 0
      parseSafe(year, month, day)?.let { found.add(it) }
    }
    return found.toList()
  }

  private fun parseSafe(year: Int, month: Int, day: Int): String? {
    if (year !in MIN_YEAR..MAX_YEAR) return null
    return try {
      LocalDate.of(year, month, day).format(DateTimeFormatter.ISO_LOCAL_DATE)
    } catch (_: Exception) {
      null
    }
  }

  private fun buildTitle(docTitle: String, sentence: String): String {
    val label = when {
      Regex("(?i)\\brenew(?:s|al|ed)?\\b").containsMatchIn(sentence) -> "Renewal"
      Regex("(?i)\\bexpir(?:es?|ation|y)\\b").containsMatchIn(sentence) -> "Expiration"
      Regex("(?i)\\bappointment|visit|flight|check-in\\b").containsMatchIn(sentence) -> "Upcoming"
      else -> "Due"
    }
    return "$label: $docTitle"
  }

  private companion object {
    const val MIN_SENTENCE_LEN = 8
    const val MAX_SNIPPET_CHARS = 180
    const val MIN_YEAR = 2000
    const val MAX_YEAR = 2100

    val CUE_REGEX = Regex(
      "(?i)\\b(?:due(?:\\s+date|\\s+by|\\s+on)?|expires?|expiration|expiry|renews?|renewal|deadline|" +
        "pay(?:ment)?\\s+(?:due|by)|valid\\s+(?:until|through|thru)|ends?\\s+on|terminate[sd]?\\s+on|" +
        "appointment|check-in|departure|must\\s+be\\s+(?:paid|filed|submitted|renewed)\\s+by)\\b",
    )
    val NEGATION_REGEX = Regex(
      "(?i)\\b(?:date\\s+of\\s+birth|dob|born\\s+on|issued\\s+on|statement\\s+date|printed\\s+on|paid\\s+on)\\b",
    )
    val ISO_DATE_REGEX = Regex("\\b(20\\d{2})-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])\\b")
    val NAMED_MONTH_REGEX = Regex(
      "(?i)\\b(Jan(?:uary|\\.)?|Feb(?:ruary|\\.)?|Mar(?:ch|\\.)?|Apr(?:il|\\.)?|May|Jun(?:e|\\.)?|" +
        "Jul(?:y|\\.)?|Aug(?:ust|\\.)?|Sep(?:t(?:ember)?|\\.)?|Oct(?:ober|\\.)?|Nov(?:ember|\\.)?|" +
        "Dec(?:ember|\\.)?)\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(20\\d{2})\\b",
    )
    val US_SLASH_DATE_REGEX = Regex("\\b(0?[1-9]|1[0-2])/(0?[1-9]|[12]\\d|3[01])/(20\\d{2})\\b")

    val ABBREVIATIONS = setOf(
      "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
      "mr", "mrs", "ms", "dr", "st", "ave", "blvd", "no", "inc", "ltd", "corp", "acct", "est",
    )

    val MONTHS = mapOf(
      "jan" to 1, "january" to 1,
      "feb" to 2, "february" to 2,
      "mar" to 3, "march" to 3,
      "apr" to 4, "april" to 4,
      "may" to 5,
      "jun" to 6, "june" to 6,
      "jul" to 7, "july" to 7,
      "aug" to 8, "august" to 8,
      "sep" to 9, "sept" to 9, "september" to 9,
      "oct" to 10, "october" to 10,
      "nov" to 11, "november" to 11,
      "dec" to 12, "december" to 12,
    )
  }
}
