package dev.bongballe.libs.base

import dev.bongballe.libs.model.DuplicateKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

private const val BYTES_PER_KB = 1_024.0
private const val BYTES_PER_MB = BYTES_PER_KB * 1_024.0
private const val BYTES_PER_GB = BYTES_PER_MB * 1_024.0
private const val DEADLINE_WINDOW_DAYS = 60L
private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val MONTH_SHORT_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM", Locale.US)

fun formatByteSize(bytes: Long): String {
  val clamped = bytes.coerceAtLeast(0L)
  return when {
    clamped < BYTES_PER_KB -> "$clamped B"
    clamped < BYTES_PER_MB -> {
      val kb = clamped / BYTES_PER_KB
      if (kb >= 100.0) String.format(Locale.US, "%.0f KB", kb) else String.format(Locale.US, "%.1f KB", kb)
    }
    clamped < BYTES_PER_GB -> String.format(Locale.US, "%.1f MB", clamped / BYTES_PER_MB)
    else -> String.format(Locale.US, "%.1f GB", clamped / BYTES_PER_GB)
  }
}

fun formatRelativeDate(
  epochMillis: Long,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): String {
  val targetDate = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  val daysDiff = ChronoUnit.DAYS.between(targetDate, today)
  return when (daysDiff) {
    0L -> "Today"
    1L -> "Yesterday"
    else -> MONTH_DAY_FORMATTER.format(targetDate)
  }
}

fun formatDeadlineBadge(
  dueDateIso: String,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): String? {
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  return formatDeadlineBadgeForDate(dueDateIso = dueDateIso, today = today)
}

fun formatDeadlineBadgeForDate(dueDateIso: String, today: LocalDate): String? {
  val dueDate = parseIsoDateOrNull(dueDateIso) ?: return null
  val daysUntil = ChronoUnit.DAYS.between(today, dueDate)
  return when {
    daysUntil < 0L -> "Overdue"
    daysUntil == 0L -> "Due today"
    daysUntil <= DEADLINE_WINDOW_DAYS -> "Due in ${daysUntil}d"
    else -> null
  }
}

fun formatDueDateMonthDay(dueDateIso: String): Pair<String, String>? {
  val dueDate = parseIsoDateOrNull(dueDateIso) ?: return null
  return MONTH_SHORT_FORMATTER.format(dueDate).uppercase(Locale.US) to dueDate.dayOfMonth.toString()
}

fun formatRelativeDuePhrase(
  dueDateIso: String,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): String? {
  val dueDate = parseIsoDateOrNull(dueDateIso) ?: return null
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  val daysUntil = ChronoUnit.DAYS.between(today, dueDate)
  return when {
    daysUntil < 0L -> "Overdue"
    daysUntil == 0L -> "Due today"
    daysUntil == 1L -> "Due tomorrow"
    daysUntil < 14L -> "In $daysUntil days"
    daysUntil <= DEADLINE_WINDOW_DAYS -> {
      val weeks = (daysUntil + 3L) / 7L
      if (weeks <= 1L) "In 1 week" else "In $weeks weeks"
    }
    else -> MONTH_DAY_FORMATTER.format(dueDate)
  }
}

fun deriveSourceLabel(relativePath: String): String {
  val normalized = relativePath.replace('\\', '/').trim('/')
  val lower = normalized.lowercase(Locale.ROOT)
  return when {
    "whatsapp" in lower -> "WhatsApp"
    "telegram" in lower -> "Telegram"
    "signal" in lower -> "Signal"
    "screenshots" in lower -> "Screenshots"
    lower.startsWith("dcim/camera") -> "Camera"
    lower.startsWith("download/") || lower == "download" -> "Downloads"
    '/' in normalized -> normalized.substringBefore('/')
    else -> "Storage"
  }
}

fun formatReadableParentFolder(relativePath: String): String {
  val normalized = relativePath.replace('\\', '/').trim('/')
  val parent = normalized.substringBeforeLast('/', "")
  if (parent.isEmpty()) return "Storage"
  val parentLower = parent.lowercase(Locale.ROOT)
  val whatsappMarker = "whatsapp/media"
  val markerIdx = parentLower.indexOf(whatsappMarker)
  if (markerIdx >= 0) {
    val afterMarker = parent.substring(markerIdx + whatsappMarker.length)
    if (afterMarker.isEmpty()) return "WhatsApp"
    if (afterMarker.startsWith('/')) {
      val tail = afterMarker.trim('/')
      return when {
        tail.isEmpty() -> "WhatsApp"
        tail.startsWith("whatsapp", ignoreCase = true) -> tail
        else -> "WhatsApp/$tail"
      }
    }
  }
  return when {
    parent.equals("Download", ignoreCase = true) -> "Downloads"
    parent.startsWith("Download/", ignoreCase = true) -> "Downloads/${parent.substring("Download/".length)}"
    else -> parent
  }
}

fun formatDuplicateLocationLabels(relativePaths: List<String>): Map<String, String> {
  val uniquePaths = relativePaths.distinct()
  val result = LinkedHashMap<String, String>(uniquePaths.size)
  val groupedByBase = uniquePaths.groupBy { deriveSourceLabel(it) }
  for ((baseLabel, paths) in groupedByBase) {
    val distinctParents = paths
      .map { it.replace('\\', '/').trim('/').substringBeforeLast('/', "").lowercase(Locale.ROOT) }
      .toSet()
    val useReadableParent = distinctParents.size > 1
    for (path in paths) {
      result[path] = if (useReadableParent) formatReadableParentFolder(path) else baseLabel
    }
  }
  return result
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

private fun parseIsoDateOrNull(isoDate: String): LocalDate? = try {
  LocalDate.parse(isoDate)
} catch (e: DateTimeParseException) {
  logcat("Formatters", LogPriority.WARN) { "Invalid deadline ISO date '$isoDate': ${e.asLog()}" }
  null
}
