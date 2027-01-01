package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Locale-aware deterministic deadline extractor supporting ISO, month-first named, day-first named
 * (including localized month names), month-year, and numeric `DD/MM/YYYY` / `MM/DD/YYYY` /
 * `DD.MM.YYYY` / `DD-MM-YYYY` dates with clause-level multilingual positive/negative cue binding,
 * past-date rejection, document-subject titles, and neighboring-line context snippets.
 */
internal class DeadlineExtractor(
  private val localeProvider: () -> Locale = { Locale.getDefault() },
  private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {

  fun extract(
    documentId: DocumentId,
    displayName: String,
    pages: List<DocumentPage>,
    nowEpochMillis: Long,
    documentSubjectHint: String? = null,
    fallbackToPageSubject: Boolean = true,
  ): List<Insight.Deadline> {
    val locale = localeProvider()
    val config = getLocaleConfig(locale)
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneIdProvider()).toLocalDate()
    val documentSubject = documentSubjectHint?.takeIf { it.isNotBlank() }
      ?: if (fallbackToPageSubject) extractDocumentSubject(pages, config) else null
    val fallbackFilename = humanizeFilename(displayName)

    val results = mutableListOf<Insight.Deadline>()
    val seenKeys = mutableSetOf<String>()

    for (page in pages) {
      val sentences = splitSentences(page.text, config.monthMap.keys)
      for ((sentenceIndex, sentence) in sentences.withIndex()) {
        val trimmed = sentence.trim()
        if (trimmed.length >= MIN_SENTENCE_LEN) {
          val matches = extractDateMatches(trimmed, config.monthMap, config.monthRegexes, config.dayFirstDefault)
          var accepted = if (matches.isNotEmpty()) filterByClauseCues(trimmed, matches, today) else emptyList()
          var effectiveSentence = trimmed
          if (matches.isNotEmpty() && accepted.isEmpty() && sentenceIndex > 0) {
            val prevTrimmed = sentences[sentenceIndex - 1].trim()
            val prevHasDates = prevTrimmed.length >= MIN_SENTENCE_LEN &&
              extractDateMatches(prevTrimmed, config.monthMap, config.monthRegexes, config.dayFirstDefault).isNotEmpty()
            val prevLooksLikeLabel = prevTrimmed.endsWith(':') ||
              prevTrimmed.endsWith('：') ||
              findLastPositiveCue(prevTrimmed) != null
            if (!prevHasDates && prevLooksLikeLabel) {
              val combined = "$prevTrimmed $trimmed"
              val offset = prevTrimmed.length + 1
              val shiftedMatches = matches.map {
                it.copy(start = it.start + offset, end = it.end + offset)
              }
              val combinedAccepted = filterByClauseCues(combined, shiftedMatches, today)
              if (combinedAccepted.isNotEmpty()) {
                accepted = combinedAccepted
                effectiveSentence = combined
              }
            }
          }
          for (item in accepted) {
            val isoDate = item.match.isoDate
            val dedupeKey = "${documentId.relativePath}|$isoDate"
            if (seenKeys.add(dedupeKey)) {
              val cleanedSentence = stripLeadingBullet(effectiveSentence)
              val sentenceNoPunct = cleanedSentence.trimEnd('.', ':', '：', '!', '?', '。', '！', '？').trim()
              val usableSubject = documentSubject?.takeUnless { it.equals(sentenceNoPunct, ignoreCase = true) }
              val clausePhrase = extractClausePhrase(effectiveSentence, item, locale)
              val title = buildTitle(
                subject = usableSubject ?: fallbackFilename,
                clausePhrase = clausePhrase,
                locale = locale,
              )
              val snippet = buildContextSnippet(
                sentences = sentences,
                sentenceIndex = sentenceIndex,
                rawSentence = effectiveSentence,
                match = item.match,
                title = title,
                documentSubject = usableSubject,
              )
              results.add(
                Insight.Deadline(
                  id = InsightId("deadline:${documentId.relativePath}:$isoDate"),
                  status = InsightStatus.NEW,
                  documentIds = listOf(documentId),
                  createdAtEpochMillis = nowEpochMillis,
                  title = title,
                  dueDateIso = isoDate,
                  contextSnippet = snippet,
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

  internal fun extractDocumentSubject(pages: List<DocumentPage>): String? =
    extractDocumentSubject(pages, getLocaleConfig(localeProvider()))

  private fun extractDocumentSubject(pages: List<DocumentPage>, config: LocaleDateConfig): String? {
    val firstPage = pages.firstOrNull { it.text.isNotBlank() } ?: return null
    val candidateLines = firstPage.text
      .lineSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .take(MAX_SUBJECT_SCAN_LINES)

    for (rawLine in candidateLines) {
      val cleaned = rawLine
        .trimStart('#', '-', '*', '•', ' ')
        .replace(WHITESPACE_REGEX, " ")
        .trim()
      if (!isValidSubjectLine(cleaned, config)) continue
      val shortened = shortenHeaderSegment(cleaned)
      return formatHeaderCasing(shortened)
    }
    return null
  }

  private fun isNoiseLine(line: String): Boolean =
    URL_REGEX.containsMatchIn(line) ||
      STATUS_BAR_REGEX.containsMatchIn(line) ||
      PAGE_NUMBER_REGEX.matches(line) ||
      line.count(Char::isLetter) < MIN_SUBJECT_LETTERS

  private fun isValidSubjectLine(line: String, config: LocaleDateConfig): Boolean {
    if (line.length !in MIN_SUBJECT_LEN..MAX_SUBJECT_LEN) return false
    if (isNoiseLine(line)) return false
    if (METADATA_LABEL_REGEX.containsMatchIn(line)) return false
    if (extractDateMatches(line, config.monthMap, config.monthRegexes, config.dayFirstDefault).isNotEmpty()) {
      return false
    }
    val nonWs = line.filterNot(Char::isWhitespace)
    if (nonWs.isEmpty()) return false
    val letterCount = nonWs.count(Char::isLetter)
    return letterCount.toDouble() / nonWs.length >= MIN_SUBJECT_LETTER_RATIO
  }

  private fun shortenHeaderSegment(line: String): String {
    if (line.length <= HEADER_SPLIT_THRESHOLD) return line
    val firstSep = listOf(" - ", " | ")
      .map { line.indexOf(it) }
      .filter { it >= MIN_SPLIT_SEGMENT_LEN }
      .minOrNull()
    return if (firstSep != null) line.substring(0, firstSep).trim() else line
  }

  private fun formatHeaderCasing(text: String): String {
    val cased = text.filter { it.isUpperCase() || it.isLowerCase() }
    if (cased.length <= MIN_ALL_CAPS_LEN) return text
    val upperRatio = cased.count(Char::isUpperCase).toDouble() / cased.length
    if (upperRatio < ALL_CAPS_RATIO_THRESHOLD) return text

    val words = text.split(' ')
    return words.mapIndexed { index, word -> formatAllCapsWord(word, isFirstWord = index == 0) }.joinToString(" ")
  }

  private fun formatAllCapsWord(word: String, isFirstWord: Boolean): String {
    if (word.any { it.isDigit() || it == '#' }) return word
    if (DOTTED_ACRONYM_REGEX.matches(word)) return word
    val letters = word.filter(Char::isLetter)
    if (letters.isEmpty()) return word
    val upperWord = letters.uppercase(Locale.ROOT)
    if (upperWord in UPPERCASE_CONNECTORS && !isFirstWord) {
      return word.lowercase(Locale.ROOT)
    }
    val isConsonantAcronym = letters.length in 2..4 &&
      letters.all { it in 'A'..'Z' && it !in ASCII_VOWELS_AND_Y }
    if (isConsonantAcronym || upperWord in KNOWN_UPPERCASE_ACRONYMS) {
      return word
    }
    return word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
  }

  internal fun humanizeFilename(displayName: String): String? {
    if (DossierNamingRules.isOpaqueFilename(displayName)) return null
    val stem = displayName.substringBeforeLast('.')
    val expanded = DossierNamingRules.splitCamelCase(stem)
      .replace(FILENAME_SEPARATOR_REGEX, " ")
      .replace(WHITESPACE_REGEX, " ")
      .trim()
    if (expanded.isEmpty()) return null
    val isAllLower = expanded.any(Char::isLetter) && expanded.none(Char::isUpperCase)
    return if (isAllLower) {
      expanded.split(' ').joinToString(" ") { word ->
        word.replaceFirstChar { it.titlecase(Locale.ROOT) }
      }
    } else {
      expanded
    }
  }

  internal fun splitSentences(text: String, monthTokens: Set<String> = emptySet()): List<String> {
    val results = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < text.length) {
      val ch = text[i]
      if (ch == '\n' || ch == ';' || ch == '；') {
        flushSentence(current, results)
      } else if (
        ch == '。' || ch == '！' || ch == '？' ||
        ((ch == '.' || ch == '!' || ch == '?') && isSentenceBoundary(text, i, monthTokens))
      ) {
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

  private fun findLastPositiveCue(text: String): MatchResult? =
    listOfNotNull(CUE_REGEX.findAll(text).lastOrNull(), CJK_CUE_REGEX.findAll(text).lastOrNull())
      .maxByOrNull { it.range.last }

  private fun findLastNegativeCue(text: String): MatchResult? =
    listOfNotNull(NEGATION_REGEX.findAll(text).lastOrNull(), CJK_NEGATION_REGEX.findAll(text).lastOrNull())
      .maxByOrNull { it.range.last }

  private fun findFirstPositiveCue(text: String): MatchResult? =
    listOfNotNull(CUE_REGEX.find(text), CJK_CUE_REGEX.find(text))
      .minByOrNull { it.range.first }

  private fun findFirstNegativeCue(text: String): MatchResult? =
    listOfNotNull(NEGATION_REGEX.find(text), CJK_NEGATION_REGEX.find(text))
      .minByOrNull { it.range.first }

  private fun filterByClauseCues(
    sentence: String,
    matches: List<DateMatch>,
    today: LocalDate,
  ): List<AcceptedMatch> {
    val accepted = mutableListOf<AcceptedMatch>()
    var prevDateEnd = 0
    for (match in matches) {
      val clauseStart = prevDateEnd
      prevDateEnd = match.end
      if (match.localDate.isBefore(today)) continue

      val beforeSlice = sentence.substring(clauseStart, match.start)
      val lastPositive = findLastPositiveCue(beforeSlice)
      val lastNegative = findLastNegativeCue(beforeSlice)
      when {
        lastPositive != null && (lastNegative == null || lastPositive.range.last > lastNegative.range.last) -> {
          accepted.add(
            AcceptedMatch(
              match = match,
              clauseStart = clauseStart,
              fromAfterSlice = false,
              cueRange = lastPositive.range,
            ),
          )
        }
        lastNegative != null -> Unit
        matches.size == 1 -> {
          val afterSlice = sentence.substring(match.end)
          val firstPositive = findFirstPositiveCue(afterSlice)
          val firstNegative = findFirstNegativeCue(afterSlice)
          if (firstPositive != null) {
            val isBeforeNegative = firstNegative == null || firstPositive.range.first < firstNegative.range.first
            if (isBeforeNegative) {
              accepted.add(
                AcceptedMatch(
                  match = match,
                  clauseStart = clauseStart,
                  fromAfterSlice = true,
                  cueRange = firstPositive.range,
                ),
              )
            }
          }
        }
      }
    }
    return accepted
  }

  private fun extractClausePhrase(sentence: String, accepted: AcceptedMatch, locale: Locale): String {
    var phrase = if (accepted.fromAfterSlice) {
      sentence.substring(accepted.match.end)
        .trimStart()
        .replace(LEADING_AFTER_CONNECTOR_REGEX, "")
        .trim()
        .trimEnd('.', ':', ',', ';', '!', '?', '-', '–', '—')
    } else {
      val rawBefore = sentence.substring(accepted.clauseStart, accepted.match.start)
      val narrowed = narrowLongBeforeSlice(rawBefore, accepted.cueRange)
      var cleaned = stripLeadingBullet(narrowed).trim()
      if (accepted.clauseStart > 0) {
        cleaned = cleaned.replace(LEADING_CONJUNCTION_REGEX, "").trim()
      }
      cleaned = cleaned.trimEnd(':', '-', ',', '–', '—', ';').trim()
      cleaned = replaceTrailingValidUntil(cleaned)
      stripTrailingConnector(cleaned)
    }
    phrase = phrase.replace(WHITESPACE_REGEX, " ").trim()
    return phrase.replaceFirstChar { it.titlecase(locale) }
  }

  private fun narrowLongBeforeSlice(beforeSlice: String, cueRange: IntRange): String {
    if (beforeSlice.length <= LONG_BEFORE_SLICE_CHARS) return beforeSlice
    val lastBoundary = SUBCLAUSE_BOUNDARY_REGEX.findAll(beforeSlice)
      .filter { it.range.last < cueRange.first }
      .lastOrNull()
    return if (lastBoundary != null) beforeSlice.substring(lastBoundary.range.last + 1) else beforeSlice
  }

  private fun replaceTrailingValidUntil(text: String): String {
    val match = TRAILING_VALID_UNTIL_REGEX.find(text) ?: return text
    val prefix = text.substring(0, match.range.first).trim()
    return if (prefix.isNotEmpty()) "$prefix ends" else text
  }

  private fun stripTrailingConnector(text: String): String {
    var current = text.trimEnd(':', '-', ',', '–', '—', ';').trim()
    var next = stripSingleTrailingConnector(current)
    while (next != null) {
      current = next
      next = stripSingleTrailingConnector(current)
    }
    return current
  }

  private fun stripSingleTrailingConnector(current: String): String? {
    val match = TRAILING_CONNECTOR_REGEX.find(current) ?: return null
    val remaining = current.substring(0, match.range.first).trimEnd(':', '-', ',', '–', '—').trim()
    return remaining.takeIf { it.isNotEmpty() && it.lowercase(Locale.ROOT) !in BARE_VALIDITY_ADJECTIVES }
  }

  private fun buildTitle(
    subject: String?,
    clausePhrase: String,
    locale: Locale,
  ): String {
    if (clausePhrase.isBlank()) {
      return truncateOnWordBoundary(subject?.takeIf { it.isNotBlank() } ?: "Upcoming deadline", MAX_TITLE_CHARS)
    }
    val cleanSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
      ?: return truncateOnWordBoundary(clausePhrase, MAX_TITLE_CHARS)

    val clauseWords = WORD_TOKEN_REGEX.findAll(clausePhrase).map { it.value }.toList()
    val subjectWords = WORD_TOKEN_REGEX.findAll(cleanSubject).map { it.value }.toList()
    val sharesNonGenericWord = clauseWords.any { word ->
      val lower = word.lowercase(Locale.ROOT)
      lower.length >= 3 &&
        lower !in GENERIC_DEADLINE_NOUNS &&
        subjectWords.any { it.equals(word, ignoreCase = true) }
    }
    if (clauseWords.size >= 2 && (clausePhrase.length >= STANDALONE_CLAUSE_MIN_CHARS || sharesNonGenericWord)) {
      return truncateOnWordBoundary(clausePhrase, MAX_TITLE_CHARS)
    }

    val firstClauseWord = clauseWords.firstOrNull()
    val lastSubjectWord = subjectWords.lastOrNull()
    val firstSubjectWord = subjectWords.firstOrNull()
    val combined = when {
      firstClauseWord != null &&
        firstClauseWord.length >= 3 &&
        lastSubjectWord != null &&
        lastSubjectWord.equals(firstClauseWord, ignoreCase = true) &&
        clauseWords.size >= 2 -> {
        val remainder = dropLeadingWord(clausePhrase, firstClauseWord)
        if (remainder.isNotEmpty()) "$cleanSubject $remainder" else cleanSubject
      }
      firstClauseWord != null &&
        firstClauseWord.length >= 3 &&
        firstSubjectWord != null &&
        firstSubjectWord.equals(firstClauseWord, ignoreCase = true) &&
        clauseWords.size >= 2 -> {
        val remainder = dropLeadingWord(clausePhrase, firstClauseWord).replaceFirstChar { it.titlecase(locale) }
        if (remainder.isNotEmpty()) "$cleanSubject · $remainder" else cleanSubject
      }
      else -> {
        val cappedSubject = if (cleanSubject.length + clausePhrase.length + 3 > MAX_TITLE_CHARS) {
          truncateOnWordBoundary(cleanSubject, MAX_COMBINED_SUBJECT_CHARS)
        } else {
          cleanSubject
        }
        "$cappedSubject · $clausePhrase"
      }
    }
    return truncateOnWordBoundary(combined, MAX_TITLE_CHARS)
  }

  private fun dropLeadingWord(phrase: String, word: String): String {
    val start = phrase.indexOf(word, ignoreCase = true)
    return if (start >= 0) phrase.substring(start + word.length).trimStart(' ', ':', '-', ',') else phrase
  }

  private fun buildContextSnippet(
    sentences: List<String>,
    sentenceIndex: Int,
    rawSentence: String,
    match: DateMatch,
    title: String,
    documentSubject: String?,
  ): String {
    val bulletPrefixLength = rawSentence.length - stripLeadingBullet(rawSentence).length
    val cleanedSentence = rawSentence.substring(bulletPrefixLength).trim()
    if (cleanedSentence.length > MAX_SNIPPET_CHARS) {
      val adjustedStart = (match.start - bulletPrefixLength).coerceIn(0, cleanedSentence.length)
      val adjustedEnd = (match.end - bulletPrefixLength).coerceIn(adjustedStart, cleanedSentence.length)
      return extractCenteredWindow(cleanedSentence, adjustedStart, adjustedEnd, MAX_SNIPPET_CHARS)
    }

    if (cleanedSentence.length < SHORT_SENTENCE_CONTEXT_THRESHOLD) {
      val prevRaw = sentences.getOrNull(sentenceIndex - 1)?.trim()
      if (prevRaw != null && isUsefulPrecedingContext(prevRaw, title, cleanedSentence, documentSubject)) {
        val combined = "$prevRaw · $cleanedSentence"
        if (combined.length <= MAX_SNIPPET_CHARS) return combined
      }
      if (documentSubject != null && isUsefulSubjectContext(documentSubject, title, cleanedSentence)) {
        val combined = "$documentSubject · $cleanedSentence"
        if (combined.length <= MAX_SNIPPET_CHARS) return combined
      }
    }
    return cleanedSentence
  }

  private fun isUsefulPrecedingContext(
    prevRaw: String,
    title: String,
    sentence: String,
    documentSubject: String?,
  ): Boolean {
    if (prevRaw.length !in MIN_PREV_CONTEXT_LEN..MAX_PREV_CONTEXT_LEN) return false
    if (prevRaw.startsWith('#') || BULLET_START_REGEX.containsMatchIn(prevRaw)) return false
    if (isNoiseLine(prevRaw)) return false
    if (NEGATION_REGEX.containsMatchIn(prevRaw)) return false
    if (PERSON_LABEL_REGEX.containsMatchIn(prevRaw)) return false
    val normalizedPrev = prevRaw.replace(WHITESPACE_REGEX, " ").trim()
    val lowerPrev = normalizedPrev.lowercase(Locale.ROOT)
    val shortenedLowerPrev = shortenHeaderSegment(normalizedPrev).lowercase(Locale.ROOT)
    val lowerTitle = title.lowercase(Locale.ROOT)
    val lowerSentence = sentence.lowercase(Locale.ROOT)
    if (lowerPrev in lowerTitle || lowerPrev in lowerSentence) return false
    if (shortenedLowerPrev in lowerTitle || shortenedLowerPrev in lowerSentence) return false
    val lowerSubject = documentSubject?.lowercase(Locale.ROOT)
    return lowerSubject == null || (lowerSubject !in lowerPrev && lowerPrev !in lowerSubject)
  }

  private fun isUsefulSubjectContext(subject: String, title: String, sentence: String): Boolean {
    val lowerSubject = subject.lowercase(Locale.ROOT)
    val lowerTitle = title.lowercase(Locale.ROOT)
    if (lowerSubject in lowerTitle || lowerSubject in sentence.lowercase(Locale.ROOT)) return false
    val titleWords = WORD_TOKEN_REGEX.findAll(lowerTitle).map { it.value }.filter { it.length >= 3 }.toSet()
    val subjectWords = WORD_TOKEN_REGEX.findAll(lowerSubject).map { it.value }.filter { it.length >= 3 }.toSet()
    return subjectWords.none { it in titleWords }
  }

  private fun extractCenteredWindow(text: String, matchStart: Int, matchEnd: Int, maxChars: Int): String {
    val budget = (maxChars - 2).coerceAtLeast(1)
    val center = (matchStart + matchEnd) / 2
    val half = budget / 2
    var start = (center - half).coerceAtLeast(0)
    var end = (start + budget).coerceAtMost(text.length)
    if (end == text.length) {
      start = (end - budget).coerceAtLeast(0)
    }
    if (start > 0) {
      val nextSpace = text.indexOf(' ', start)
      if (nextSpace in start until matchStart) start = nextSpace + 1
    }
    if (end < text.length) {
      val prevSpace = text.lastIndexOf(' ', end)
      if (prevSpace > matchEnd) end = prevSpace
    }
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    return prefix + text.substring(start, end).trim() + suffix
  }

  private fun truncateOnWordBoundary(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    val budget = (maxChars - 1).coerceAtLeast(1)
    val spaceIdx = text.lastIndexOf(' ', budget)
    val cut = if (spaceIdx >= maxChars / 2) spaceIdx else budget
    return text.substring(0, cut).trimEnd(' ', '·', '-', ',', ':') + "…"
  }

  private fun stripLeadingBullet(text: String): String =
    text.replace(LEADING_BULLET_REGEX, "")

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
    YMD_DATE_REGEX.findAll(sentence).forEach { match ->
      parseSafe(
        match.groupValues[1].toInt(),
        match.groupValues[3].toInt(),
        match.groupValues[4].toInt(),
      )?.let { addIfNonOverlapping(matches, match.range.first, match.range.last + 1, it) }
    }
    CJK_DATE_REGEX.findAll(sentence).forEach { match ->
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
    localDate: LocalDate,
  ) {
    val overlaps = matches.any { start < it.end && end > it.start }
    if (!overlaps) {
      matches.add(DateMatch(start = start, end = end, localDate = localDate))
    }
  }

  private fun parseSafe(year: Int, month: Int, day: Int): LocalDate? {
    if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12 || day !in 1..31) return null
    return try {
      LocalDate.of(year, month, day)
    } catch (_: Exception) {
      null
    }
  }

  private fun parseMonthYearSafe(year: Int, month: Int): LocalDate? {
    if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12) return null
    return try {
      YearMonth.of(year, month).atEndOfMonth()
    } catch (_: Exception) {
      null
    }
  }

  private fun getLocaleConfig(locale: Locale): LocaleDateConfig =
    localeConfigCache.computeIfAbsent(locale.toLanguageTag()) {
      val monthMap = buildMonthMap(locale)
      LocaleDateConfig(
        monthMap = monthMap,
        dayFirstDefault = prefersDayFirst(locale),
        monthRegexes = buildMonthRegexes(monthMap.keys),
      )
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
    val flags = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    return MonthRegexes(
      monthFirst = Pattern.compile(
        "(?<![\\p{L}\\p{Nd}])($pattern)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(20\\d{2})(?![\\p{L}\\p{Nd}])",
        flags,
      ).toRegex(),
      dayFirst = Pattern.compile(
        "(?<![\\p{L}\\p{Nd}])(\\d{1,2})(?:st|nd|rd|th|\\.)?\\s+(?:de\\s+|of\\s+)?($pattern)\\.?,?\\s+" +
          "(20\\d{2})(?![\\p{L}\\p{Nd}])",
        flags,
      ).toRegex(),
      monthYear = Pattern.compile(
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

  private data class DateMatch(val start: Int, val end: Int, val localDate: LocalDate) {
    val isoDate: String
      get() = localDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
  }

  private data class AcceptedMatch(
    val match: DateMatch,
    val clauseStart: Int,
    val fromAfterSlice: Boolean,
    val cueRange: IntRange,
  )

  private data class MonthRegexes(val monthFirst: Regex, val dayFirst: Regex, val monthYear: Regex)

  private data class LocaleDateConfig(
    val monthMap: Map<String, Int>,
    val dayFirstDefault: Boolean,
    val monthRegexes: MonthRegexes,
  )

  private companion object {
    const val MIN_SENTENCE_LEN = 8
    const val MAX_SNIPPET_CHARS = 180
    const val MAX_TITLE_CHARS = 72
    const val MAX_COMBINED_SUBJECT_CHARS = 40
    const val LONG_BEFORE_SLICE_CHARS = 60
    const val STANDALONE_CLAUSE_MIN_CHARS = 24
    const val SHORT_SENTENCE_CONTEXT_THRESHOLD = 85
    const val MIN_PREV_CONTEXT_LEN = 4
    const val MAX_PREV_CONTEXT_LEN = 80
    const val MAX_SUBJECT_SCAN_LINES = 8
    const val MIN_SUBJECT_LEN = 4
    const val MAX_SUBJECT_LEN = 76
    const val MIN_SUBJECT_LETTERS = 2
    const val MIN_SUBJECT_LETTER_RATIO = 0.5
    const val HEADER_SPLIT_THRESHOLD = 36
    const val MIN_SPLIT_SEGMENT_LEN = 6
    const val MIN_ALL_CAPS_LEN = 6
    const val ALL_CAPS_RATIO_THRESHOLD = 0.8
    const val MIN_YEAR = 2000
    const val MAX_YEAR = 2100

    val UNICODE_FLAGS = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    val localeConfigCache = ConcurrentHashMap<String, LocaleDateConfig>()

    val WHITESPACE_REGEX = Regex("\\s+")
    val WORD_TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]+(?:-[\\p{L}\\p{Nd}]+)*")
    val FILENAME_SEPARATOR_REGEX = Regex("[_-]+")
    val BULLET_START_REGEX = Regex("^[-*•]\\s*")
    val LEADING_BULLET_REGEX = Regex("^(?:[-*•#]+\\s+)+")
    val SUBCLAUSE_BOUNDARY_REGEX = Regex("(?:[,:]\\s+|\\||\\s+-\\s+)")
    val DOTTED_ACRONYM_REGEX = Regex("^[A-Z](?:\\.[A-Z])+\\.?$")
    val URL_REGEX = Regex("(?i)(?:https?://|www\\.)")
    val PAGE_NUMBER_REGEX = Regex("(?i)^page\\s+\\d+(?:\\s+of\\s+\\d+)?$")
    val STATUS_BAR_REGEX = Regex(
      "(?i)(?:\\b\\d{1,2}:\\d{2}(?:\\s*[ap]m)?\\b|\\b5g\\b|\\blte\\b|\\bwi-?fi\\b|\\b\\d{1,3}%)",
    )
    val METADATA_LABEL_REGEX = Pattern.compile(
      "^(?:date|statement\\s+date|account|page|tel|phone|email|address|to|from|patient|holder|" +
        "insured|tenant|employee|name|policy\\s+number|policy\\s*#|plate)\\s*:" +
        "|^confirmation\\b",
      UNICODE_FLAGS,
    ).toRegex()
    val PERSON_LABEL_REGEX = Pattern.compile(
      "^(?:patient|tenant|holder|insured|employee|name)\\s*:",
      UNICODE_FLAGS,
    ).toRegex()
    val LEADING_CONJUNCTION_REGEX = Pattern.compile(
      "^(?:and|und|et|y|e|or|oder)(?![\\p{L}\\p{Nd}])\\s*",
      UNICODE_FLAGS,
    ).toRegex()
    val LEADING_AFTER_CONNECTOR_REGEX = Pattern.compile(
      "^(?:[:\\-,–—]+\\s*|(?:is\\s+(?:the|a)|is)(?![\\p{L}\\p{Nd}])\\s*)+",
      UNICODE_FLAGS,
    ).toRegex()
    val TRAILING_VALID_UNTIL_REGEX = Pattern.compile(
      "\\bvalid\\s+(?:until|through|thru)$",
      UNICODE_FLAGS,
    ).toRegex()
    val TRAILING_CONNECTOR_REGEX = Pattern.compile(
      "(?<![\\p{L}\\p{Nd}])(?:avant\\s+le|is\\s+the|is\\s+a|on|by|before|at|am|bis|zum|le|el|del|" +
        "il|al|em|for|of|is)$",
      UNICODE_FLAGS,
    ).toRegex()

    val ASCII_VOWELS_AND_Y = setOf('A', 'E', 'I', 'O', 'U', 'Y')
    val UPPERCASE_CONNECTORS = setOf(
      "THE", "AND", "FOR", "OF", "IN", "ON", "TO", "AT", "BY", "OR",
      "DE", "DU", "LA", "LE", "LES", "DES", "ET",
      "DER", "DIE", "DAS", "UND", "VON", "ZU",
      "DEL", "EL", "LOS", "LAS", "Y",
      "DI", "DA", "IL", "LO", "DO", "DOS", "E",
    )
    val KNOWN_UPPERCASE_ACRONYMS = setOf(
      "IRS", "HOA", "VAT", "GST", "EIN", "PIN", "VIN", "TIN", "ITIN", "SSN", "DOB", "ID", "IT",
      "US", "USA", "UK", "EU", "UN", "AC", "ER", "GP", "CPA", "MBA", "DDS", "DVM",
      "HSA", "FSA", "HMO", "PPO", "EPO", "IRA", "APR", "APY", "ATM", "SLA", "NDA", "MSA", "SOW",
      "PTO", "ROI", "FAQ", "URL", "API", "HVAC", "COBRA", "FMLA", "HIPAA", "SEPA", "IBAN", "BIC",
      "SWIFT", "NIF", "NIE", "CURP", "ABN", "ACN", "TFN", "PAN", "UPI", "GSTIN", "SIN", "CRA",
      "HMRC", "DVLA", "AAA", "AARP",
    )
    val BARE_VALIDITY_ADJECTIVES = setOf("valid", "gültig", "valable", "válido", "valido")
    val GENERIC_DEADLINE_NOUNS = setOf(
      "policy", "invoice", "payment", "bill", "coverage", "contract", "agreement", "subscription",
      "account", "plan", "registration", "statement", "notice", "order", "booking", "reservation",
      "due", "ends", "expires", "renews", "renewal", "expiration", "deadline", "check-in",
    )

    val CUE_REGEX = Pattern.compile(
      "(?<![\\p{L}\\p{Nd}])(?:" +
        // English
        "due(?!\\s+to(?![\\p{L}\\p{Nd}]))(?:\\s+date|\\s+by|\\s+on)?|expires?|expiration|expiry|renews?|renewal|" +
        "deadline|pay(?:ment)?\\s+(?:due|by)|valid\\s+(?:until|through|thru)|ends?(?:\\s+on)?|" +
        "terminat(?:es?|ed|ion)|closing\\s+date|maturity\\s+date|coverage\\s+period\\s+ends?|appointment|" +
        "check-in|departure|must\\s+be\\s+(?:paid|filed|submitted|renewed)\\s+by|" +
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
    val NEGATION_REGEX = Pattern.compile(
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
    val YMD_DATE_REGEX = Regex("\\b(20\\d{2})([./])(0?[1-9]|1[0-2])\\2(0?[1-9]|[12]\\d|3[01])\\b")
    val CJK_DATE_REGEX = Regex("(20\\d{2})\\s*[年년]\\s*(0?[1-9]|1[0-2])\\s*[月월]\\s*(0?[1-9]|[12]\\d|3[01])\\s*[日일]")
    val CJK_CUE_REGEX = Regex(
      "付款截止|有效期至|截止|到期|缴款|有效至|期限|支払い期限|支払期限|締め切り|締切|有効期限|更新期限|満了|납부기한|유효기간|마감|만료|기한",
    )
    val CJK_NEGATION_REGEX = Regex("签发|发行|出生|开票|生效|生年月日|請求日|発行|開始|생년월일|시작일|발행")
    val NUMERIC_DATE_REGEX = Regex("\\b(\\d{1,2})([./-])(\\d{1,2})\\2(20\\d{2})\\b")

    val ABBREVIATIONS = setOf(
      "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
      "mr", "mrs", "ms", "dr", "st", "ave", "blvd", "no", "inc", "ltd", "corp", "acct", "est",
    )
  }
}
