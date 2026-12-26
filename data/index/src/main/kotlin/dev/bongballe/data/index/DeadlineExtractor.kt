package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.zacsweers.metro.Inject
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * Deterministic deadline extractor that locates cue words (expire, renew, due, valid until,
 * appointment, next service, ends) and extracts the date immediately following the cue.
 */
@Inject
internal class DeadlineExtractor {

  fun extract(
    document: DocumentMetadata,
    pages: List<DocumentPage>,
    createdAtEpochMillis: Long,
  ): List<Insight.Deadline> {
    val results = mutableListOf<Insight.Deadline>()
    val seenKeys = HashSet<String>()

    for (page in pages) {
      val sentences = SENTENCE_SPLIT_REGEX.split(page.text)
      for (rawSentence in sentences) {
        val sentence = rawSentence.trim()
        if (sentence.isEmpty()) continue

        for (cueMatch in CUE_REGEX.findAll(sentence)) {
          val afterCue = sentence.substring(cueMatch.range.last + 1).take(MAX_LOOKAHEAD_CHARS)
          val isoDate = findFirstDateIso(afterCue)
          val key = if (isoDate != null) "${document.id.relativePath}#$isoDate" else null
          if (isoDate != null && key != null && seenKeys.add(key)) {
            results.add(
              Insight.Deadline(
                id = InsightId("deadline:$key"),
                status = InsightStatus.NEW,
                documentIds = listOf(document.id),
                createdAtEpochMillis = createdAtEpochMillis,
                title = document.displayName.substringBeforeLast('.'),
                dueDateIso = isoDate,
                contextSnippet = sentence.take(MAX_SNIPPET_CHARS),
                pageNumber = page.pageNumber,
              ),
            )
          }
        }
      }
    }
    return results
  }

  internal fun findFirstDateIso(text: String): String? {
    val candidates = mutableListOf<Pair<Int, String>>()

    ISO_DATE_REGEX.find(text)?.let { match ->
      parseIso(match.groupValues[1], match.groupValues[2], match.groupValues[3])
        ?.let { candidates.add(match.range.first to it) }
    }
    MONTH_DAY_YEAR_REGEX.find(text)?.let { match ->
      parseMonthDayYear(match.groupValues[1], match.groupValues[2], match.groupValues[3])
        ?.let { candidates.add(match.range.first to it) }
    }
    SLASH_DATE_REGEX.find(text)?.let { match ->
      parseSlashDate(match.groupValues[1], match.groupValues[2], match.groupValues[3])
        ?.let { candidates.add(match.range.first to it) }
    }
    MONTH_YEAR_REGEX.find(text)?.let { match ->
      parseMonthYear(match.groupValues[1], match.groupValues[2])
        ?.let { candidates.add(match.range.first to it) }
    }

    return candidates.minByOrNull { it.first }?.second
  }

  private fun parseIso(y: String, m: String, d: String): String? =
    runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()).toString() }.getOrNull()

  private fun parseSlashDate(m: String, d: String, y: String): String? {
    val year = y.toIntOrNull() ?: return null
    if (year !in VALID_YEAR_RANGE) return null
    return runCatching { LocalDate.of(year, m.toInt(), d.toInt()).toString() }.getOrNull()
  }

  private fun parseMonthDayYear(monthName: String, dayStr: String, yearStr: String): String? {
    val month = MONTH_MAP[monthName.lowercase(Locale.US)] ?: return null
    val day = dayStr.toIntOrNull() ?: return null
    val year = yearStr.toIntOrNull() ?: return null
    if (year !in VALID_YEAR_RANGE) return null
    return runCatching { LocalDate.of(year, month, day).toString() }.getOrNull()
  }

  private fun parseMonthYear(monthName: String, yearStr: String): String? {
    val month = MONTH_MAP[monthName.lowercase(Locale.US)] ?: return null
    val year = yearStr.toIntOrNull() ?: return null
    if (year !in VALID_YEAR_RANGE) return null
    return runCatching { YearMonth.of(year, month).atDay(1).toString() }.getOrNull()
  }

  private companion object {
    const val MAX_LOOKAHEAD_CHARS = 64
    const val MAX_SNIPPET_CHARS = 180
    val VALID_YEAR_RANGE = 2000..2100

    val SENTENCE_SPLIT_REGEX = Regex("[.\\n;]+")
    val CUE_REGEX = Regex(
      "(?i)\\b(expires?|expiring|expiration|renews?|renewal|due(?:\\s+date|\\s+by|\\s+on)?|" +
        "valid\\s+(?:until|thru|through)|appointment|next\\s+service|ends?|ending|deadline)\\b",
    )
    val ISO_DATE_REGEX = Regex("\\b(20\\d{2})-(0?[1-9]|1[0-2])-(0?[1-9]|[12]\\d|3[01])\\b")
    val SLASH_DATE_REGEX = Regex("(?<!\\$|\\d)\\b(0?[1-9]|1[0-2])/(0?[1-9]|[12]\\d|3[01])/(20\\d{2})\\b")
    const val MONTH_PATTERN =
      "(january|jan|february|feb|march|mar|april|apr|may|june|jun|" +
        "july|jul|august|aug|september|sep|sept|october|oct|november|nov|december|dec)"
    val MONTH_DAY_YEAR_REGEX = Regex("(?i)\\b$MONTH_PATTERN\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(20\\d{2})\\b")
    val MONTH_YEAR_REGEX = Regex("(?i)\\b$MONTH_PATTERN\\.?\\s+(20\\d{2})\\b")

    val MONTH_MAP = mapOf(
      "january" to 1,
      "jan" to 1,
      "february" to 2,
      "feb" to 2,
      "march" to 3,
      "mar" to 3,
      "april" to 4,
      "apr" to 4,
      "may" to 5,
      "june" to 6,
      "jun" to 6,
      "july" to 7,
      "jul" to 7,
      "august" to 8,
      "aug" to 8,
      "september" to 9,
      "sep" to 9,
      "sept" to 9,
      "october" to 10,
      "oct" to 10,
      "november" to 11,
      "nov" to 11,
      "december" to 12,
      "dec" to 12,
    )
  }
}
