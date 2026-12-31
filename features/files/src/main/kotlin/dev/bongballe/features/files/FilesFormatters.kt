package dev.bongballe.features.files

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

private const val BYTES_PER_KB = 1_024.0
private const val BYTES_PER_MB = BYTES_PER_KB * 1_024.0
private const val BYTES_PER_GB = BYTES_PER_MB * 1_024.0
internal const val TRASH_RETENTION_DAYS = 30
private const val DEADLINE_WINDOW_DAYS = 60L
private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)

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

fun formatTrashDeletedAgo(trashedAtMillis: Long, nowEpochMillis: Long): String {
  val elapsedDays = TimeUnit.MILLISECONDS.toDays((nowEpochMillis - trashedAtMillis).coerceAtLeast(0L))
  return when (elapsedDays) {
    0L -> "Deleted today"
    1L -> "Deleted yesterday"
    else -> "Deleted ${elapsedDays}d ago"
  }
}

fun computeTrashDaysRemaining(trashedAtMillis: Long, nowEpochMillis: Long): Int {
  val elapsedDays = TimeUnit.MILLISECONDS.toDays((nowEpochMillis - trashedAtMillis).coerceAtLeast(0L)).toInt()
  return (TRASH_RETENTION_DAYS - elapsedDays).coerceIn(0, TRASH_RETENTION_DAYS)
}

fun formatDeadlineBadge(
  dueDateIso: String,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): String? {
  val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
  return formatDeadlineBadgeForDate(dueDateIso = dueDateIso, today = today)
}

internal fun formatDeadlineBadgeForDate(dueDateIso: String, today: LocalDate): String? {
  val dueDate = try {
    LocalDate.parse(dueDateIso)
  } catch (e: DateTimeParseException) {
    logcat("FilesFormatters", LogPriority.WARN) { "Invalid deadline ISO date '$dueDateIso': ${e.asLog()}" }
    return null
  }
  val daysUntil = ChronoUnit.DAYS.between(today, dueDate)
  return when {
    daysUntil < 0L -> "Overdue"
    daysUntil == 0L -> "Due today"
    daysUntil <= DEADLINE_WINDOW_DAYS -> "Due in ${daysUntil}d"
    else -> null
  }
}
