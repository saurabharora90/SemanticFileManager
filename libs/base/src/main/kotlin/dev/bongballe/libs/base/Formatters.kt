package dev.bongballe.libs.base

import dev.bongballe.libs.model.DuplicateKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

private const val BYTES_PER_KB = 1_024.0
private const val BYTES_PER_MB = BYTES_PER_KB * 1_024.0
private const val BYTES_PER_GB = BYTES_PER_MB * 1_024.0
const val UPCOMING_DEADLINE_WINDOW_DAYS = 60L
private val monthDayFormatters = ConcurrentHashMap<String, DateTimeFormatter>()
private val monthShortFormatters = ConcurrentHashMap<String, DateTimeFormatter>()

private fun monthDayFormatter(locale: Locale): DateTimeFormatter =
  monthDayFormatters.computeIfAbsent(locale.toLanguageTag()) {
    DateTimeFormatter.ofPattern("MMM d", locale)
  }

private fun monthShortFormatter(locale: Locale): DateTimeFormatter =
  monthShortFormatters.computeIfAbsent(locale.toLanguageTag()) {
    DateTimeFormatter.ofPattern("MMM", locale)
  }

fun formatByteSize(bytes: Long, locale: Locale = Locale.getDefault()): String {
  val clamped = bytes.coerceAtLeast(0L)
  return when {
    clamped < BYTES_PER_KB -> "$clamped B"
    clamped < BYTES_PER_MB -> {
      val kb = clamped / BYTES_PER_KB
      if (kb >= 100.0) String.format(locale, "%.0f KB", kb) else String.format(locale, "%.1f KB", kb)
    }
    clamped < BYTES_PER_GB -> String.format(locale, "%.1f MB", clamped / BYTES_PER_MB)
    else -> String.format(locale, "%.1f GB", clamped / BYTES_PER_GB)
  }
}

fun formatRelativeDate(
  epochMillis: Long,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
  locale: Locale = Locale.getDefault(),
): String {
  val targetDate = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  val daysDiff = ChronoUnit.DAYS.between(targetDate, today)
  return when (daysDiff) {
    0L -> "Today"
    1L -> "Yesterday"
    else -> monthDayFormatter(locale).format(targetDate)
  }
}

fun parseDeadlineDateOrNull(dueDateIso: String): LocalDate? = try {
  LocalDate.parse(dueDateIso)
} catch (e: DateTimeParseException) {
  logcat("Formatters", LogPriority.WARN) { "Invalid deadline ISO date '$dueDateIso': ${e.asLog()}" }
  null
}

fun isFutureOrTodayDeadline(dueDateIso: String, today: LocalDate): Boolean =
  parseDeadlineDateOrNull(dueDateIso)?.let { !it.isBefore(today) } == true

fun isUpcomingDeadline(
  dueDateIso: String,
  today: LocalDate,
  windowDays: Long = UPCOMING_DEADLINE_WINDOW_DAYS,
): Boolean {
  val dueDate = parseDeadlineDateOrNull(dueDateIso) ?: return false
  return ChronoUnit.DAYS.between(today, dueDate) in 0L..windowDays
}

fun isRedundantDeadlineSubtitle(title: String, subtitle: String): Boolean {
  val normalizedTitle = normalizeDeadlineComparisonText(title)
  val normalizedSubtitle = normalizeDeadlineComparisonText(subtitle)
  return normalizedSubtitle.isEmpty() || normalizedSubtitle == normalizedTitle
}

private fun normalizeDeadlineComparisonText(text: String): String =
  text.trim().trimEnd('.', ':', ',', '!').trim().lowercase(Locale.ROOT)

fun formatDeadlineBadge(
  dueDateIso: String,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): String? {
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  return formatDeadlineBadgeForDate(dueDateIso = dueDateIso, today = today)
}

fun formatDeadlineBadgeForDate(dueDateIso: String, today: LocalDate): String? {
  val dueDate = parseDeadlineDateOrNull(dueDateIso) ?: return null
  val daysUntil = ChronoUnit.DAYS.between(today, dueDate)
  return when {
    daysUntil < 0L -> null
    daysUntil == 0L -> "Due today"
    daysUntil <= UPCOMING_DEADLINE_WINDOW_DAYS -> "Due in ${daysUntil}d"
    else -> null
  }
}

fun formatDueDateMonthDay(
  dueDateIso: String,
  locale: Locale = Locale.getDefault(),
): Pair<String, String>? {
  val dueDate = parseDeadlineDateOrNull(dueDateIso) ?: return null
  return monthShortFormatter(locale).format(dueDate).uppercase(locale) to dueDate.dayOfMonth.toString()
}

fun formatRelativeDuePhrase(
  dueDateIso: String,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
  locale: Locale = Locale.getDefault(),
): String? {
  val dueDate = parseDeadlineDateOrNull(dueDateIso) ?: return null
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  val daysUntil = ChronoUnit.DAYS.between(today, dueDate)
  return when {
    daysUntil < 0L -> null
    daysUntil == 0L -> "Due today"
    daysUntil == 1L -> "Due tomorrow"
    daysUntil < 14L -> "In $daysUntil days"
    daysUntil <= UPCOMING_DEADLINE_WINDOW_DAYS -> {
      val weeks = (daysUntil + 3L) / 7L
      if (weeks <= 1L) "In 1 week" else "In $weeks weeks"
    }
    else -> monthDayFormatter(locale).format(dueDate)
  }
}

fun deriveSourceLabel(relativePath: String): String {
  val parentSegments = parentSegmentsOf(relativePath)
  return parentSegments.lastOrNull() ?: "Storage"
}

fun formatDuplicateLocationLabels(relativePaths: List<String>): Map<String, String> {
  val uniquePaths = relativePaths.distinct()
  if (uniquePaths.isEmpty()) return emptyMap()

  val segmentsByPath = uniquePaths.associateWith(::parentSegmentsOf)
  val canonicalParents = LinkedHashMap<String, List<String>>()
  val keyByPath = HashMap<String, String>(uniquePaths.size)
  for (path in uniquePaths) {
    val segments = segmentsByPath.getValue(path)
    val key = segments.joinToString("/").lowercase(Locale.ROOT)
    canonicalParents.putIfAbsent(key, segments)
    keyByPath[path] = key
  }

  val labelByParentKey = if (canonicalParents.size <= 1) {
    canonicalParents.mapValues { (_, segments) -> segments.lastOrNull() ?: "Storage" }
  } else {
    disambiguateParentLabels(canonicalParents)
  }

  val result = LinkedHashMap<String, String>(uniquePaths.size)
  for (path in uniquePaths) {
    result[path] = labelByParentKey.getValue(keyByPath.getValue(path))
  }
  return result
}

private fun parentSegmentsOf(relativePath: String): List<String> {
  val normalized = relativePath.replace('\\', '/').trim('/')
  val parent = normalized.substringBeforeLast('/', "")
  if (parent.isEmpty()) return emptyList()
  return parent.split('/').filter { it.isNotEmpty() }
}

private fun disambiguateParentLabels(canonicalParents: Map<String, List<String>>): Map<String, String> {
  val allSegments = canonicalParents.values.toList()
  val commonPrefixLen = computeCommonPrefixLength(allSegments)
  if (commonPrefixLen > 0) {
    val slices = canonicalParents.mapValues { (_, segments) ->
      segments.drop(commonPrefixLen - 1)
    }
    return ensureUniqueLabels(
      rawByKey = slices,
      fullByKey = slices,
    )
  }

  val resolved = LinkedHashMap<String, String>(canonicalParents.size)
  val initialByKey = canonicalParents.mapValues { (_, segments) ->
    segments.lastOrNull() ?: "Storage"
  }
  val buckets = canonicalParents.keys.groupBy { initialByKey.getValue(it).lowercase(Locale.ROOT) }
  for (bucketKeys in buckets.values) {
    if (bucketKeys.size == 1) {
      val key = bucketKeys.single()
      resolved[key] = initialByKey.getValue(key)
    } else {
      val bucketParents = bucketKeys.associateWith { canonicalParents.getValue(it) }
      val maxDepth = bucketParents.values.maxOf { it.size }
      var suffixLen = 2
      while (suffixLen < maxDepth) {
        val rawSuffixKeys = bucketParents.values.map { segments ->
          segments.takeLast(suffixLen).joinToString("/").lowercase(Locale.ROOT)
        }.toSet()
        if (rawSuffixKeys.size == bucketParents.size) break
        suffixLen++
      }
      val suffixByKey = bucketParents.mapValues { (_, segments) -> segments.takeLast(suffixLen) }
      val reservedLower = initialByKey.values.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
      resolved.putAll(
        ensureUniqueLabels(
          rawByKey = suffixByKey,
          fullByKey = bucketParents,
          reservedLower = reservedLower,
        ),
      )
    }
  }
  return resolved
}

private fun computeCommonPrefixLength(segmentLists: List<List<String>>): Int {
  val minSize = segmentLists.minOfOrNull { it.size } ?: return 0
  var prefixLen = 0
  while (prefixLen < minSize) {
    val expected = segmentLists.first()[prefixLen].lowercase(Locale.ROOT)
    val allMatch = segmentLists.all { it[prefixLen].lowercase(Locale.ROOT) == expected }
    if (!allMatch) break
    prefixLen++
  }
  return prefixLen
}

private fun formatCompactSegments(segments: List<String>): String = when {
  segments.isEmpty() -> "Storage"
  segments.size <= 3 -> segments.joinToString("/")
  else -> "${segments.first()}/…/${segments.last()}"
}

private fun ensureUniqueLabels(
  rawByKey: Map<String, List<String>>,
  fullByKey: Map<String, List<String>>,
  reservedLower: Set<String> = emptySet(),
): Map<String, String> {
  val compacted = rawByKey.mapValues { (_, segments) -> formatCompactSegments(segments) }
  val collidingNormalized = compacted.values
    .groupingBy { it.lowercase(Locale.ROOT) }
    .eachCount()
    .filterValues { it > 1 }
    .keys
  if (collidingNormalized.isEmpty()) return compacted
  val occupiedLower = buildSet {
    addAll(reservedLower)
    compacted.values.forEach { add(it.lowercase(Locale.ROOT)) }
    fullByKey.values.forEach { segments ->
      if (segments.isNotEmpty()) add(segments.joinToString("/").lowercase(Locale.ROOT))
    }
  }
  return compacted.mapValues { (key, label) ->
    if (label.lowercase(Locale.ROOT) in collidingNormalized) {
      val full = fullByKey.getValue(key)
      if (full.isEmpty()) disambiguatedRootLabel(occupiedLower) else full.joinToString("/")
    } else {
      label
    }
  }
}

private fun disambiguatedRootLabel(occupiedLower: Set<String>): String = when {
  "internal storage" !in occupiedLower -> "Internal storage"
  "storage root" !in occupiedLower -> "Storage root"
  else -> "/"
}

fun formatDuplicateGroupTitle(kind: DuplicateKind, memberCount: Int): String {
  val label = when (kind) {
    DuplicateKind.EXACT -> "Exact duplicate"
    DuplicateKind.VERSION_CHAIN -> "Version chain"
    DuplicateKind.NEAR -> "Similar files"
  }
  return "$label · $memberCount files"
}

fun formatDuplicateGroupRationale(kind: DuplicateKind, relativePaths: List<String>): String {
  val folderCount = relativePaths
    .map { it.replace('\\', '/').trim('/').substringBeforeLast('/', "") }
    .distinct()
    .size
  return when (kind) {
    DuplicateKind.EXACT -> if (folderCount > 1) {
      "Identical file in $folderCount folders"
    } else {
      "Identical file copies in the same folder"
    }
    DuplicateKind.VERSION_CHAIN -> "Same document family, keeping newest copy"
    DuplicateKind.NEAR -> "Visually or closely matching files, keeping best copy"
  }
}

fun formatTrashUndoMessage(
  count: Int,
  singleItemName: String?,
  pluralNoun: String = "items",
): String = if (count == 1 && !singleItemName.isNullOrBlank()) {
  "Moved $singleItemName to Trash · Kept for 30 days"
} else {
  "Moved $count $pluralNoun to Trash · Kept for 30 days"
}

/** Formats indexed document and image counts without assuming every image is a screenshot. */
fun formatSearchableInventorySummary(
  searchableDocumentCount: Int,
  searchableImageCount: Int,
): String = buildList {
  if (searchableDocumentCount > 0) {
    val noun = if (searchableDocumentCount == 1) "PDF or doc" else "PDFs & docs"
    add("$searchableDocumentCount $noun")
  }
  if (searchableImageCount > 0) {
    val noun = if (searchableImageCount == 1) "image" else "images"
    add("$searchableImageCount $noun")
  }
}.joinToString(" and ")
