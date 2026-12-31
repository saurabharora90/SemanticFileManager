package dev.bongballe.semanticfilemanager.notifications

import dev.bongballe.libs.base.deriveSourceLabel
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatDuplicateLocationLabels
import dev.bongballe.libs.base.formatRelativeDuePhrase
import dev.bongballe.libs.base.parseDeadlineDateOrNull
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.UserPreferences
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

internal sealed interface PlannedNotification {
  val notificationId: Int
  val channelId: String
  val insightIds: List<InsightId>
  val title: String
  val body: String

  data class SingleDeadline(
    val insightId: InsightId,
    override val title: String,
    override val body: String,
    val dueDateIso: String,
    val calendarTitle: String,
    val calendarDescription: String? = null,
  ) : PlannedNotification {
    override val notificationId: Int = InsightNotificationPlanner.deadlineNotificationId(insightId)
    override val channelId: String = InsightNotificationPlanner.CHANNEL_DEADLINES
    override val insightIds: List<InsightId> = listOf(insightId)
  }

  data class BatchedDeadlines(
    override val insightIds: List<InsightId>,
    override val title: String,
    override val body: String,
  ) : PlannedNotification {
    override val notificationId: Int = InsightNotificationPlanner.BATCHED_DEADLINES_NOTIFICATION_ID
    override val channelId: String = InsightNotificationPlanner.CHANNEL_DEADLINES
  }

  data class SingleDuplicate(val insightId: InsightId, override val title: String, override val body: String) :
    PlannedNotification {
    override val notificationId: Int = InsightNotificationPlanner.duplicateNotificationId(insightId)
    override val channelId: String = InsightNotificationPlanner.CHANNEL_DUPLICATES
    override val insightIds: List<InsightId> = listOf(insightId)
  }

  data class BatchedDuplicates(
    override val insightIds: List<InsightId>,
    override val title: String,
    override val body: String,
  ) : PlannedNotification {
    override val notificationId: Int = InsightNotificationPlanner.BATCHED_DUPLICATES_NOTIFICATION_ID
    override val channelId: String = InsightNotificationPlanner.CHANNEL_DUPLICATES
  }

  data class WeeklyStorageDigest(val insightId: InsightId, override val title: String, override val body: String) :
    PlannedNotification {
    override val notificationId: Int = InsightNotificationPlanner.WEEKLY_DIGEST_NOTIFICATION_ID
    override val channelId: String = InsightNotificationPlanner.CHANNEL_STORAGE_DIGEST
    override val insightIds: List<InsightId> = listOf(insightId)
  }
}

internal object InsightNotificationPlanner {
  const val CHANNEL_DEADLINES = "semantic_deadlines"
  const val CHANNEL_DUPLICATES = "semantic_duplicates"
  const val CHANNEL_STORAGE_DIGEST = "semantic_storage_digest"
  const val CHANNEL_INDEX_COMPLETE = "semantic_index_complete"

  const val BATCHED_DEADLINES_NOTIFICATION_ID = 2_001
  const val BATCHED_DUPLICATES_NOTIFICATION_ID = 2_002
  const val WEEKLY_DIGEST_NOTIFICATION_ID = 2_003
  const val INDEX_COMPLETE_NOTIFICATION_ID = 2_004

  private const val DEADLINE_ID_BASE = 20_000
  private const val DUPLICATE_ID_BASE = 30_000
  private const val ID_HASH_MASK = 0x1FFF
  private const val DEADLINE_WINDOW_DAYS = 30L
  private const val INDIVIDUAL_DEADLINE_LIMIT = 2
  private const val INDIVIDUAL_DUPLICATE_LIMIT = 1
  val WEEKLY_DIGEST_COOLDOWN_MS: Long = TimeUnit.DAYS.toMillis(7)

  fun deadlineNotificationId(insightId: InsightId): Int =
    DEADLINE_ID_BASE + (insightId.value.hashCode() and ID_HASH_MASK)

  fun duplicateNotificationId(insightId: InsightId): Int =
    DUPLICATE_ID_BASE + (insightId.value.hashCode() and ID_HASH_MASK)

  fun plan(
    insights: List<Insight>,
    preferences: UserPreferences,
    nowEpochMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): List<PlannedNotification> = buildList {
    if (preferences.deadlineRemindersEnabled) {
      addAll(planDeadlines(insights, nowEpochMillis, zoneId))
    }

    val duplicateNotifications = if (preferences.duplicateAlertsEnabled) {
      planDuplicates(insights)
    } else {
      emptyList()
    }
    addAll(duplicateNotifications)

    if (preferences.weeklyStorageDigestEnabled && duplicateNotifications.isEmpty()) {
      planWeeklyDigest(insights, preferences, nowEpochMillis)?.let(::add)
    }
  }

  private fun planDeadlines(
    insights: List<Insight>,
    nowEpochMillis: Long,
    zoneId: ZoneId,
  ): List<PlannedNotification> {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
    val eligible = insights
      .filterIsInstance<Insight.Deadline>()
      .filter { it.status == InsightStatus.NEW && it.notifiedAtEpochMillis == null }
      .mapNotNull { deadline ->
        val dueDate = parseDeadlineDateOrNull(deadline.dueDateIso) ?: return@mapNotNull null
        val daysUntil = ChronoUnit.DAYS.between(today, dueDate)
        if (daysUntil in 0L..DEADLINE_WINDOW_DAYS) dueDate to deadline else null
      }
      .sortedWith(
        compareBy<Pair<LocalDate, Insight.Deadline>> { it.first }
          .thenBy { it.second.createdAtEpochMillis },
      )
      .map { it.second }

    if (eligible.isEmpty()) return emptyList()
    return if (eligible.size <= INDIVIDUAL_DEADLINE_LIMIT) {
      eligible.map { deadline ->
        val relative = formatRelativeDuePhrase(deadline.dueDateIso, nowEpochMillis, zoneId) ?: deadline.dueDateIso
        val fileName = deadline.documentIds.first().relativePath.substringAfterLast('/')
        PlannedNotification.SingleDeadline(
          insightId = deadline.id,
          title = deadline.title,
          body = "$relative · $fileName",
          dueDateIso = deadline.dueDateIso,
          calendarTitle = deadline.title,
          calendarDescription = deadline.contextSnippet.takeIf { it.isNotBlank() },
        )
      }
    } else {
      val first = eligible.first()
      val relative = formatRelativeDuePhrase(first.dueDateIso, nowEpochMillis, zoneId) ?: first.dueDateIso
      listOf(
        PlannedNotification.BatchedDeadlines(
          insightIds = eligible.map { it.id },
          title = "${eligible.size} upcoming deadlines",
          body = "Next: ${first.title} ($relative)",
        ),
      )
    }
  }

  private fun planDuplicates(insights: List<Insight>): List<PlannedNotification> {
    val eligible = insights
      .filterIsInstance<Insight.Duplicate>()
      .filter {
        it.status == InsightStatus.NEW &&
          it.notifiedAtEpochMillis == null &&
          it.group.reclaimableBytes > 0L
      }
      .sortedWith(
        compareByDescending<Insight.Duplicate> { it.group.reclaimableBytes }
          .thenBy { it.id.value },
      )

    if (eligible.isEmpty()) return emptyList()
    return if (eligible.size <= INDIVIDUAL_DUPLICATE_LIMIT) {
      val dup = eligible.single()
      val keep = dup.group.members.firstOrNull { it.id == dup.group.suggestedKeepId } ?: dup.group.members.first()
      val copies = dup.group.members
        .filter { it.id != keep.id }
        .sortedWith(
          compareByDescending<DocumentMetadata> { it.lastModifiedEpochMillis }
            .thenBy { it.id.relativePath },
        )
      val newestCopy = copies.firstOrNull()
      val locationLabels = formatDuplicateLocationLabels(dup.group.members.map { it.id.relativePath })
      val keepLoc = locationLabels[keep.id.relativePath] ?: deriveSourceLabel(keep.id.relativePath)
      val copyLoc = newestCopy?.let { locationLabels[it.id.relativePath] ?: deriveSourceLabel(it.id.relativePath) }
      val distinctCopyLoc = copies
        .map { locationLabels[it.id.relativePath] ?: deriveSourceLabel(it.id.relativePath) }
        .firstOrNull { it != keepLoc }
      val savings = formatByteSize(dup.group.reclaimableBytes)
      val body = when {
        copies.size > 1 && distinctCopyLoc != null ->
          "${copies.size} extra copies (including $distinctCopyLoc) match $keepLoc · Save $savings"
        copies.size > 1 ->
          "${dup.group.members.size} copies in $keepLoc · Save $savings"
        newestCopy != null && newestCopy.displayName != keep.displayName && copyLoc != null && copyLoc != keepLoc ->
          "${newestCopy.displayName} in $copyLoc matches $keepLoc · Save $savings"
        newestCopy != null && newestCopy.displayName != keep.displayName ->
          "${newestCopy.displayName} matches original in $keepLoc · Save $savings"
        copyLoc != null && copyLoc != keepLoc ->
          "Copy in $copyLoc matches $keepLoc · Save $savings"
        else ->
          "${dup.group.members.size} copies in $keepLoc · Save $savings"
      }
      listOf(
        PlannedNotification.SingleDuplicate(
          insightId = dup.id,
          title = "Duplicate of ${keep.displayName}",
          body = body,
        ),
      )
    } else {
      val top = eligible.first()
      val topKeep = top.group.members.firstOrNull { it.id == top.group.suggestedKeepId } ?: top.group.members.first()
      val totalBytes = eligible.sumOf { it.group.reclaimableBytes }
      listOf(
        PlannedNotification.BatchedDuplicates(
          insightIds = eligible.map { it.id },
          title = "${eligible.size} duplicate groups found",
          body = "Including ${topKeep.displayName} · Free up ${formatByteSize(totalBytes)}",
        ),
      )
    }
  }

  private fun planWeeklyDigest(
    insights: List<Insight>,
    preferences: UserPreferences,
    nowEpochMillis: Long,
  ): PlannedNotification.WeeklyStorageDigest? {
    val savings = insights
      .filterIsInstance<Insight.StorageSavings>()
      .firstOrNull {
        it.status != InsightStatus.DISMISSED &&
          it.status != InsightStatus.DONE &&
          (it.reclaimableBytes > 0L || it.staleFileCount > 0)
      } ?: return null

    val lastDigestAt = listOfNotNull(
      preferences.lastStorageDigestNotifiedEpochMillis,
      savings.notifiedAtEpochMillis,
    ).maxOrNull()
    if (lastDigestAt != null && nowEpochMillis - lastDigestAt < WEEKLY_DIGEST_COOLDOWN_MS) {
      return null
    }

    val title = if (savings.reclaimableBytes > 0L) {
      "Free up ${formatByteSize(savings.reclaimableBytes)}"
    } else {
      val noun = if (savings.staleFileCount == 1) "file" else "files"
      "${savings.staleFileCount} large $noun untouched"
    }
    val bodyParts = buildList {
      if (savings.duplicateGroupCount > 0) {
        val noun = if (savings.duplicateGroupCount == 1) "group" else "groups"
        add("${savings.duplicateGroupCount} duplicate $noun")
      }
      if (savings.staleFileCount > 0 && savings.reclaimableBytes > 0L) {
        val noun = if (savings.staleFileCount == 1) "file" else "files"
        add("${savings.staleFileCount} large untouched $noun")
      }
    }
    val body = bodyParts.joinToString(" · ").ifEmpty { "Tap to review and free up space" }
    return PlannedNotification.WeeklyStorageDigest(
      insightId = savings.id,
      title = title,
      body = body,
    )
  }
}
