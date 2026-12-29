package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Locale-aware deterministic deadline extractor supporting ISO, month-first named, day-first named
 * (including localized month names), month-year, and numeric `DD/MM/YYYY` / `MM/DD/YYYY` /
 * `DD.MM.YYYY` / `DD-MM-YYYY` dates with clause-level multilingual positive/negative cue binding.
 */
internal class DeadlineExtractor(private val localeProvider: () -> Locale = { Locale.getDefault() }) {

  fun extract(
    documentId: DocumentId,
    displayName: String,
    pages: List<DocumentPage>,
    nowEpochMillis: Long,
  ): List<Insight.Deadline> {
    val locale = localeProvider()
    val config = localeConfigCache.computeIfAbsent(locale.toLanguageTag()) {
      val monthMap = buildMonthMap(locale)
      LocaleDateConfig(
        monthMap = monthMap,
        dayFirstDefault = prefersDayFirst(locale),
        monthRegexes = buildMonthRegexes(monthMap.keys),
      )
    }

    val results = mutableListOf<Insight.Deadline>()
    val seenKeys = mutableSetOf<String>()
    val docTitle = displayName.substringBeforeLast('.')

    for (page in pages) {
      val sentences = splitSentences(page.text, config.monthMap.keys)
      for (sentence in sentences) {
        val trimmed = sentence.trim()
        if (trimmed.length >= MIN_SENTENCE_LEN) {
          val matches = extractDateMatches(trimmed, config.monthMap, config.monthRegexes, config.dayFirstDefault)
          val accepted = if (matches.isNotEmpty()) filterByClauseCues(trimmed, matches) else emptyList()
          for (isoDate in accepted) {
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

  internal fun splitSentences(text: String, monthTokens: Set<String> = emptySet()): List<String> {
    val results = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < text.length) {
      val ch = text[i]
      if (ch == '\n' || ch == ';') {
        flushSentence(current, results)
      } else if ((ch == '.' || ch == '!' || ch == '?') && isSentenceBoundary(text, i, monthTokens)) {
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

  private fun isSentenceBoundary(text: String, index: Int, monthTokens: Set<String>): Boolean {
    val ch = text[index]
    if (ch != '.') return true
    val next = text.getOrNull(index + 1)
    if (next != null && next.isDigit()) return false
    if (next != null && !next.isWhitespace()) return false
    var wordStart = index - 1
    while (wordStart >= 0 && (text[wordStart].isLetter() || text[wordStart].isDigit())) {
      wordStart--
    }
    val prevWord = text.substring(wordStart + 1, index).lowercase(Locale.ROOT)
    // Only suppress "." for day ordinals (1..31) followed by a recognized month token (e.g., "15. März 2027").
    val prevDay = prevWord.toIntOrNull()
    if (prevDay != null && prevDay in 1..31 && isFollowedByMonthToken(text, index + 1, monthTokens)) {
      return false
    }
    return prevWord !in ABBREVIATIONS && prevWord !in monthTokens
  }

  private fun isFollowedByMonthToken(text: String, startIndex: Int, monthTokens: Set<String>): Boolean {
    if (monthTokens.isEmpty()) return false
    var pos = startIndex
    while (pos < text.length && text[pos].isWhitespace()) pos++
    val wordStart = pos
    while (pos < text.length && (text[pos].isLetter() || text[pos] == '.')) pos++
    if (pos == wordStart) return false
    val candidate = normalizeMonthKey(text.substring(wordStart, pos))
    return candidate in monthTokens
  }

  private fun flushSentence(buffer: StringBuilder, out: MutableList<String>) {
    val s = buffer.toString().trim()
    if (s.isNotEmpty()) out.add(s)
    buffer.setLength(0)
  }

  private fun filterByClauseCues(sentence: String, matches: List<DateMatch>): List<String> {
    val accepted = LinkedHashSet<String>()
    var prevDateEnd = 0
    for (match in matches) {
      val beforeSlice = sentence.substring(prevDateEnd, match.start)
      val lastPositive = CUE_REGEX.findAll(beforeSlice).lastOrNull()?.range?.last ?: -1
      val lastNegative = NEGATION_REGEX.findAll(beforeSlice).lastOrNull()?.range?.last ?: -1
      val acceptedByPrefix = when {
        lastPositive > lastNegative -> true
        lastNegative >= 0 -> false
        matches.size == 1 -> {
          val afterSlice = sentence.substring(match.end)
          CUE_REGEX.containsMatchIn(afterSlice)
        }
        else -> false
      }
      if (acceptedByPrefix) {
        accepted.add(match.isoDate)
      }
      prevDateEnd = match.end
    }
    return accepted.toList()
  }

  private fun extractDateMatches(
    sentence: String,
    monthMap: Map<String, Int>,
    monthRegexes: MonthRegexes,
    dayFirstDefault: Boolean,
  ): List<DateMatch> {
    val matches = mutableListOf<DateMatch>()

    ISO_DATE_REGEX.findAll(sentence).forEach { match ->
      parseSafe(
        match.groupValues[1].toInt(),
        match.groupValues[2].toInt(),
        match.groupValues[3].toInt(),
      )?.let { addIfNonOverlapping(matches, match.range.first, match.range.last + 1, it) }
    }
    monthRegexes.monthFirst.findAll(sentence).forEach { match ->
      val month = monthMap[normalizeMonthKey(match.groupValues[1])]
      val day = match.groupValues[2].toIntOrNull()
      val year = match.groupValues[3].toIntOrNull()
      if (month != null && day != null && year != null) {
        parseSafe(year, month, day)?.let {
          addIfNonOverlapping(matches, match.range.first, match.range.last + 1, it)
        }
      }
    }
    monthRegexes.dayFirst.findAll(sentence).forEach { match ->
      val day = match.groupValues[1].toIntOrNull()
      val month = monthMap[normalizeMonthKey(match.groupValues[2])]
      val year = match.groupValues[3].toIntOrNull()
      if (day != null && month != null && year != null) {
        parseSafe(year, month, day)?.let {
          addIfNonOverlapping(matches, match.range.first, match.range.last + 1, it)
        }
      }
    }
    NUMERIC_DATE_REGEX.findAll(sentence).forEach { match ->
      val first = match.groupValues[1].toIntOrNull()
      val sep = match.groupValues[2]
      val second = match.groupValues[3].toIntOrNull()
      val year = match.groupValues[4].toIntOrNull()
      if (first != null && second != null && year != null) {
        val (day, month) = resolveNumericDayMonth(first, second, sep, dayFirstDefault)
        parseSafe(year, month, day)?.let {
          addIfNonOverlapping(matches, match.range.first, match.range.last + 1, it)
        }
      }
    }
    monthRegexes.monthYear.findAll(sentence).forEach { match ->
      val month = monthMap[normalizeMonthKey(match.groupValues[1])]
      val year = match.groupValues[2].toIntOrNull()
      if (month != null && year != null) {
        parseMonthYearSafe(year, month)?.let {
          addIfNonOverlapping(matches, match.range.first, match.range.last + 1, it)
        }
      }
    }
    return matches.sortedBy { it.start }
  }

  private fun resolveNumericDayMonth(
    first: Int,
    second: Int,
    separator: String,
    dayFirstDefault: Boolean,
  ): Pair<Int, Int> = when {
    first > 12 && second in 1..12 -> first to second
    second > 12 && first in 1..12 -> second to first
    separator == "." -> first to second
    dayFirstDefault -> first to second
    else -> second to first
  }

  private fun addIfNonOverlapping(
    matches: MutableList<DateMatch>,
    start: Int,
    end: Int,
    isoDate: String,
  ) {
    val overlaps = matches.any { start < it.end && end > it.start }
    if (!overlaps) {
      matches.add(DateMatch(start = start, end = end, isoDate = isoDate))
    }
  }

  private fun parseSafe(year: Int, month: Int, day: Int): String? {
    if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12 || day !in 1..31) return null
    return try {
      LocalDate.of(year, month, day).format(DateTimeFormatter.ISO_LOCAL_DATE)
    } catch (_: Exception) {
      null
    }
  }

  private fun parseMonthYearSafe(year: Int, month: Int): String? {
    if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12) return null
    return try {
      YearMonth.of(year, month).atEndOfMonth().format(DateTimeFormatter.ISO_LOCAL_DATE)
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

  private fun buildMonthMap(locale: Locale): Map<String, Int> {
    val map = LinkedHashMap<String, Int>()
    val styles = arrayOf(
      TextStyle.FULL,
      TextStyle.SHORT,
      TextStyle.FULL_STANDALONE,
      TextStyle.SHORT_STANDALONE,
    )
    val locales = if (locale.language == Locale.ENGLISH.language) {
      listOf(Locale.ENGLISH)
    } else {
      listOf(Locale.ENGLISH, locale)
    }
    for (loc in locales) {
      for (month in Month.entries) {
        for (style in styles) {
          val raw = month.getDisplayName(style, loc).trim()
          val key = normalizeMonthKey(raw)
          if (key.length >= 2 && key.any(Char::isLetter)) {
            map.putIfAbsent(key, month.value)
          }
        }
      }
    }
    map.putIfAbsent("sept", Month.SEPTEMBER.value)
    return map
  }

  private fun buildMonthRegexes(keys: Set<String>): MonthRegexes {
    val pattern = keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
    val flags = java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE
    return MonthRegexes(
      monthFirst = java.util.regex.Pattern.compile(
        "(?<![\\p{L}\\p{Nd}])($pattern)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(20\\d{2})(?![\\p{L}\\p{Nd}])",
        flags,
      ).toRegex(),
      dayFirst = java.util.regex.Pattern.compile(
        "(?<![\\p{L}\\p{Nd}])(\\d{1,2})(?:st|nd|rd|th|\\.)?\\s+(?:de\\s+|of\\s+)?($pattern)\\.?,?\\s+" +
          "(20\\d{2})(?![\\p{L}\\p{Nd}])",
        flags,
      ).toRegex(),
      monthYear = java.util.regex.Pattern.compile(
        "(?<![\\p{L}\\p{Nd}])($pattern)\\.?,?\\s+(20\\d{2})(?![\\p{L}\\p{Nd}])",
        flags,
      ).toRegex(),
    )
  }

  private fun normalizeMonthKey(raw: String): String =
    raw.trim().trimEnd('.').lowercase(Locale.ROOT)

  private fun prefersDayFirst(locale: Locale): Boolean {
    val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
      FormatStyle.SHORT,
      null,
      IsoChronology.INSTANCE,
      locale,
    )
    val dayIndex = pattern.indexOf('d')
    val monthIndex = pattern.indexOf('M')
    return dayIndex in 0 until monthIndex
  }

  private data class DateMatch(val start: Int, val end: Int, val isoDate: String)

  private data class MonthRegexes(val monthFirst: Regex, val dayFirst: Regex, val monthYear: Regex)

  private data class LocaleDateConfig(
    val monthMap: Map<String, Int>,
    val dayFirstDefault: Boolean,
    val monthRegexes: MonthRegexes,
  )

  private companion object {
    const val MIN_SENTENCE_LEN = 8
    const val MAX_SNIPPET_CHARS = 180
    const val MIN_YEAR = 2000
    const val MAX_YEAR = 2100

    val UNICODE_FLAGS = java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE
    val localeConfigCache = ConcurrentHashMap<String, LocaleDateConfig>()

    val CUE_REGEX = java.util.regex.Pattern.compile(
      "(?<![\\p{L}\\p{Nd}])(?:" +
        // English
        "due(?:\\s+date|\\s+by|\\s+on)?|expires?|expiration|expiry|renews?|renewal|deadline|" +
        "pay(?:ment)?\\s+(?:due|by)|valid\\s+(?:until|through|thru)|ends?(?:\\s+on)?|terminat(?:es?|ed|ion)|" +
        "closing\\s+date|maturity\\s+date|coverage\\s+period\\s+ends?|appointment|check-in|departure|" +
        "must\\s+be\\s+(?:paid|filed|submitted|renewed)\\s+by|" +
        // German
        "fällig(?:keitsdatum)?|frist|zahlbar\\s+bis|zahlung\\s+bis|gültig\\s+bis|läuft\\s+ab|ablauf(?:datum)?|" +
        "endet(?:\\s+am)?|kündigungsfrist|verlängerung|termin|" +
        // French
        "échéance|payable\\s+(?:le|avant\\s+le)|expire(?:\\s+le)?|expirant|valable\\s+jusqu(?:'au|\\s+au)|" +
        "date\\s+limite|se\\s+termine\\s+le|fin\\s+le|renouvellement|rendez-vous|" +
        // Spanish
        "vence(?:\\s+el)?|vencimiento|fecha\\s+límite|pagar\\s+antes\\s+del?|válido\\s+hasta|" +
        "expira(?:\\s+el)?|renovación|cita|" +
        // Italian
        "scadenza|scade(?:\\s+il)?|entro\\s+il|valido\\s+fino\\s+al|rinnovo|appuntamento|" +
        // Portuguese
        "vencimento|vence(?:\\s+em)?|prazo|válido\\s+até|expira(?:\\s+em)?|renovação" +
        ")(?![\\p{L}\\p{Nd}])",
      UNICODE_FLAGS,
    ).toRegex()
    val NEGATION_REGEX = java.util.regex.Pattern.compile(
      "(?<![\\p{L}\\p{Nd}])(?:" +
        // English
        "begins?(?:\\s+on)?|starts?(?:\\s+on)?|commenc(?:es?|ing)|effective(?:\\s+date)?|" +
        "issue\\s+date|issued(?:\\s+on)?|date\\s+of\\s+birth|dob|born(?:\\s+on)?|statement\\s+date|" +
        "printed(?:\\s+on)?|paid(?:\\s+on)?|invoice\\s+date|signed(?:\\s+on)?|created(?:\\s+on)?|" +
        "valid\\s+from|" +
        // German
        "beginnt(?:\\s+am)?|gültig\\s+ab|vertragsbeginn|ausgestellt\\s+am|rechnungsdatum|" +
        "geburtsdatum|bezahlt\\s+am|unterzeichnet\\s+am|" +
        // French
        "commence(?:\\s+le)?|début(?:e)?\\s+le|valable\\s+à\\s+partir\\s+du|émis\\s+le|" +
        "date\\s+de\\s+naissance|date\\s+de\\s+facture|payé\\s+le|signé\\s+le|" +
        // Spanish
        "comienza(?:\\s+el)?|válido\\s+desde|emitido\\s+el|fecha\\s+de\\s+nacimiento|" +
        "fecha\\s+de\\s+factura|pagado\\s+el|firmado\\s+el|" +
        // Italian
        "inizia(?:\\s+il)?|valido\\s+dal|emesso\\s+il|data\\s+di\\s+nascita|pagato\\s+il|firmato\\s+il|" +
        // Portuguese
        "inicia(?:\\s+em)?|válido\\s+a\\s+partir\\s+de|emitido\\s+em|data\\s+de\\s+nascimento|pago\\s+em" +
        ")(?![\\p{L}\\p{Nd}])",
      UNICODE_FLAGS,
    ).toRegex()
    val ISO_DATE_REGEX = Regex("\\b(20\\d{2})-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])\\b")
    val NUMERIC_DATE_REGEX = Regex("\\b(\\d{1,2})([./-])(\\d{1,2})\\2(20\\d{2})\\b")

    val ABBREVIATIONS = setOf(
      "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
      "mr", "mrs", "ms", "dr", "st", "ave", "blvd", "no", "inc", "ltd", "corp", "acct", "est",
    )
  }
}
