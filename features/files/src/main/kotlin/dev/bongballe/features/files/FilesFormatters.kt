package dev.bongballe.features.files

import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import dev.bongballe.libs.base.formatByteSize as baseFormatByteSize
import dev.bongballe.libs.base.formatDeadlineBadge as baseFormatDeadlineBadge
import dev.bongballe.libs.base.formatDeadlineBadgeForDate as baseFormatDeadlineBadgeForDate
import dev.bongballe.libs.base.formatRelativeDate as baseFormatRelativeDate

internal const val TRASH_RETENTION_DAYS = 30

fun formatByteSize(bytes: Long): String = baseFormatByteSize(bytes)

fun formatRelativeDate(
  epochMillis: Long,
  nowEpochMillis: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): String = baseFormatRelativeDate(epochMillis, nowEpochMillis, zoneId)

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
): String? = baseFormatDeadlineBadge(dueDateIso, nowEpochMillis, zoneId)

internal fun formatDeadlineBadgeForDate(dueDateIso: String, today: LocalDate): String? =
  baseFormatDeadlineBadgeForDate(dueDateIso = dueDateIso, today = today)
