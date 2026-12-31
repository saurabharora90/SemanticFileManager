package dev.bongballe.semanticfilemanager.notifications

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.UserPreferences
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import org.junit.Test

class InsightNotificationPlannerTest {

  private val zoneId = ZoneId.of("UTC")
  private val today = LocalDate.of(2026, 11, 1)
  private val nowEpochMillis = today.atStartOfDay(zoneId).toInstant().toEpochMilli()

  @Test
  fun deadlines_filter0To30DayWindowAndBatchAtThreeOrMore() {
    val overdue = deadline("d:overdue", "Overdue bill", today.minusDays(1))
    val dueToday = deadline("d:today", "Pay rent", today)
    val dueIn10 = deadline("d:10", "Renew license", today.plusDays(10))
    val dueIn30 = deadline("d:30", "File taxes", today.plusDays(30))
    val dueIn31 = deadline("d:31", "Too far", today.plusDays(31))
    val alreadyNotified =
      deadline("d:notified", "Already sent", today.plusDays(5), notifiedAt = nowEpochMillis - 1_000L)
    val seen = deadline("d:seen", "Already seen", today.plusDays(5), status = InsightStatus.SEEN)

    val twoPlans = InsightNotificationPlanner.plan(
      insights = listOf(overdue, dueIn10, dueToday, dueIn31, alreadyNotified, seen),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    )
    assertThat(twoPlans).hasSize(2)
    assertThat(twoPlans[0]).isInstanceOf(PlannedNotification.SingleDeadline::class.java)
    assertThat(twoPlans[0].insightIds).containsExactly(dueToday.id)
    assertThat(twoPlans[1].insightIds).containsExactly(dueIn10.id)

    val batchedPlans = InsightNotificationPlanner.plan(
      insights = listOf(overdue, dueToday, dueIn10, dueIn30, dueIn31),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    )
    assertThat(batchedPlans).hasSize(1)
    val batch = batchedPlans.single() as PlannedNotification.BatchedDeadlines
    assertThat(batch.title).isEqualTo("3 upcoming deadlines")
    assertThat(batch.insightIds).containsExactly(dueToday.id, dueIn10.id, dueIn30.id).inOrder()
  }

  @Test
  fun duplicates_emitSingleForOneAndBatchForTwoOrMore() {
    val dupA = duplicate("dup:a", "Policy.pdf", 4_000_000L)
    val dupB = duplicate("dup:b", "Lease.pdf", 2_000_000L)

    val single = InsightNotificationPlanner.plan(
      insights = listOf(dupA),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    )
    assertThat(single).hasSize(1)
    assertThat(single.single()).isInstanceOf(PlannedNotification.SingleDuplicate::class.java)

    val batched = InsightNotificationPlanner.plan(
      insights = listOf(dupA, dupB),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    )
    assertThat(batched).hasSize(1)
    val batch = batched.single() as PlannedNotification.BatchedDuplicates
    assertThat(batch.title).isEqualTo("2 duplicate groups found")
    assertThat(batch.insightIds).containsExactly(dupA.id, dupB.id).inOrder()
  }

  @Test
  fun weeklyDigest_respectsCooldownsFromPrefsAndInsightAndSuppressesWhenDuplicateFires() {
    val savings = Insight.StorageSavings(
      id = InsightId("savings:global"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Download/big.mp4")),
      createdAtEpochMillis = nowEpochMillis - TimeUnit.DAYS.toMillis(10),
      notifiedAtEpochMillis = null,
      reclaimableBytes = 50L * 1_024L * 1_024L,
      duplicateGroupCount = 2,
      staleFileCount = 1,
    )
    val dup = duplicate("dup:new", "Receipt.pdf", 3_000_000L)

    // Suppressed when duplicate fires in same pass.
    assertThat(
      InsightNotificationPlanner.plan(
        insights = listOf(savings, dup),
        preferences = UserPreferences(),
        nowEpochMillis = nowEpochMillis,
        zoneId = zoneId,
      ).filterIsInstance<PlannedNotification.WeeklyStorageDigest>(),
    ).isEmpty()

    // Suppressed when prefs timestamp is within 7 days.
    assertThat(
      InsightNotificationPlanner.plan(
        insights = listOf(savings),
        preferences = UserPreferences(
          lastStorageDigestNotifiedEpochMillis = nowEpochMillis - TimeUnit.DAYS.toMillis(6),
        ),
        nowEpochMillis = nowEpochMillis,
        zoneId = zoneId,
      ),
    ).isEmpty()

    // Suppressed when insight timestamp is within 7 days.
    assertThat(
      InsightNotificationPlanner.plan(
        insights = listOf(savings.copy(notifiedAtEpochMillis = nowEpochMillis - TimeUnit.DAYS.toMillis(3))),
        preferences = UserPreferences(),
        nowEpochMillis = nowEpochMillis,
        zoneId = zoneId,
      ),
    ).isEmpty()

    // Fires once 7 full days have elapsed.
    val fired = InsightNotificationPlanner.plan(
      insights = listOf(savings.copy(notifiedAtEpochMillis = nowEpochMillis - TimeUnit.DAYS.toMillis(7))),
      preferences = UserPreferences(
        lastStorageDigestNotifiedEpochMillis = nowEpochMillis - TimeUnit.DAYS.toMillis(7),
      ),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    )
    assertThat(fired).hasSize(1)
    assertThat(fired.single()).isInstanceOf(PlannedNotification.WeeklyStorageDigest::class.java)
    assertThat(fired.single().body).isEqualTo("2 duplicate groups · 1 large untouched file")
  }

  @Test
  fun toggles_independentlyDisableEachNotificationCategory() {
    val deadline = deadline("d:1", "Pay tax", today.plusDays(3))
    val dup = duplicate("dup:1", "Copy.pdf", 1_000_000L)
    val savings = Insight.StorageSavings(
      id = InsightId("savings:global"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Download/old.mp4")),
      createdAtEpochMillis = nowEpochMillis,
      reclaimableBytes = 10_000_000L,
      duplicateGroupCount = 0,
      staleFileCount = 1,
    )

    assertThat(
      InsightNotificationPlanner.plan(
        insights = listOf(deadline, dup, savings),
        preferences = UserPreferences(
          deadlineRemindersEnabled = false,
          duplicateAlertsEnabled = false,
          weeklyStorageDigestEnabled = false,
        ),
        nowEpochMillis = nowEpochMillis,
        zoneId = zoneId,
      ),
    ).isEmpty()

    val onlyDigest = InsightNotificationPlanner.plan(
      insights = listOf(deadline, dup, savings),
      preferences = UserPreferences(
        deadlineRemindersEnabled = false,
        duplicateAlertsEnabled = false,
        weeklyStorageDigestEnabled = true,
      ),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    )
    assertThat(onlyDigest).hasSize(1)
    assertThat(onlyDigest.single()).isInstanceOf(PlannedNotification.WeeklyStorageDigest::class.java)
  }

  @Test
  fun singleDuplicate_usesSuggestedKeepMemberRatherThanFirstElement() {
    val nonKeep = DocumentMetadata(
      id = DocumentId("Download/random_copy.pdf"),
      displayName = "random_copy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 3_000_000L,
      lastModifiedEpochMillis = nowEpochMillis - 10_000L,
    )
    val keep = DocumentMetadata(
      id = DocumentId("Documents/primary_lease.pdf"),
      displayName = "primary_lease.pdf",
      type = DocumentType.PDF,
      sizeBytes = 3_000_000L,
      lastModifiedEpochMillis = nowEpochMillis,
    )
    val dup = Insight.Duplicate(
      id = InsightId("dup:order"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = nowEpochMillis,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = keep.id,
        members = listOf(nonKeep, keep),
      ),
    )

    val planned = InsightNotificationPlanner.plan(
      insights = listOf(dup),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.SingleDuplicate
    assertThat(planned.title).isEqualTo("Duplicate of primary_lease.pdf")
    assertThat(planned.body).isEqualTo("random_copy.pdf in Download matches Documents · Save 2.9 MB")
  }

  @Test
  fun duplicates_formatSameNameSubfoldersMultiCopyAndBatchedBodies() {
    val policyDocs = DocumentMetadata(
      id = DocumentId("Documents/policy.pdf"),
      displayName = "policy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_000_000L,
      lastModifiedEpochMillis = nowEpochMillis,
    )
    val policyDownloads = policyDocs.copy(id = DocumentId("Download/policy.pdf"))
    val sameNamePlanned = InsightNotificationPlanner.plan(
      insights = listOf(
        Insight.Duplicate(
          id = InsightId("dup:same-name"),
          status = InsightStatus.NEW,
          createdAtEpochMillis = nowEpochMillis,
          group = DuplicateGroup(DuplicateKind.EXACT, policyDocs.id, listOf(policyDocs, policyDownloads)),
        ),
      ),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.SingleDuplicate
    assertThat(sameNamePlanned.title).isEqualTo("Duplicate of policy.pdf")
    assertThat(sameNamePlanned.body).isEqualTo("Copy in Download matches Documents · Save 1.9 MB")

    val sub2025 = policyDocs.copy(id = DocumentId("Documents/2025/policy.pdf"))
    val sub2026 = policyDocs.copy(id = DocumentId("Documents/2026/policy.pdf"))
    val subfolderPlanned = InsightNotificationPlanner.plan(
      insights = listOf(
        Insight.Duplicate(
          id = InsightId("dup:sub"),
          status = InsightStatus.NEW,
          createdAtEpochMillis = nowEpochMillis,
          group = DuplicateGroup(DuplicateKind.EXACT, sub2025.id, listOf(sub2025, sub2026)),
        ),
      ),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.SingleDuplicate
    assertThat(subfolderPlanned.title).isEqualTo("Duplicate of policy.pdf")
    assertThat(subfolderPlanned.body).isEqualTo("Copy in Documents/2026 matches Documents/2025 · Save 1.9 MB")

    val copyWa = policyDocs.copy(
      id = DocumentId("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/policy.pdf"),
      lastModifiedEpochMillis = nowEpochMillis + 5_000L,
    )
    val threeCopyPlanned = InsightNotificationPlanner.plan(
      insights = listOf(
        Insight.Duplicate(
          id = InsightId("dup:3"),
          status = InsightStatus.NEW,
          createdAtEpochMillis = nowEpochMillis,
          group = DuplicateGroup(DuplicateKind.EXACT, policyDocs.id, listOf(policyDocs, policyDownloads, copyWa)),
        ),
      ),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.SingleDuplicate
    assertThat(threeCopyPlanned.body)
      .isEqualTo("2 extra copies (including WhatsApp Documents) match Documents · Save 3.8 MB")

    val dl1 = policyDownloads.copy(id = DocumentId("Download/policy.pdf"), lastModifiedEpochMillis = nowEpochMillis)
    val dl2 = policyDownloads.copy(
      id = DocumentId("Download/policy (1).pdf"),
      lastModifiedEpochMillis = nowEpochMillis + 1_000L,
    )
    val dl3 = policyDownloads.copy(
      id = DocumentId("Download/policy (2).pdf"),
      lastModifiedEpochMillis = nowEpochMillis + 2_000L,
    )
    val threeSameFolder = InsightNotificationPlanner.plan(
      insights = listOf(
        Insight.Duplicate(
          id = InsightId("dup:3-same"),
          status = InsightStatus.NEW,
          createdAtEpochMillis = nowEpochMillis,
          group = DuplicateGroup(DuplicateKind.EXACT, dl1.id, listOf(dl1, dl2, dl3)),
        ),
      ),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.SingleDuplicate
    assertThat(threeSameFolder.body).isEqualTo("3 copies in Download · Save 3.8 MB")

    val newerDocsCopy = policyDocs.copy(
      id = DocumentId("Documents/policy (1).pdf"),
      lastModifiedEpochMillis = nowEpochMillis + 10_000L,
    )
    val olderDownloadsCopy = policyDownloads.copy(lastModifiedEpochMillis = nowEpochMillis - 10_000L)
    val threeMixedOldestDistinct = InsightNotificationPlanner.plan(
      insights = listOf(
        Insight.Duplicate(
          id = InsightId("dup:3-mixed"),
          status = InsightStatus.NEW,
          createdAtEpochMillis = nowEpochMillis,
          group = DuplicateGroup(
            kind = DuplicateKind.EXACT,
            suggestedKeepId = policyDocs.id,
            members = listOf(policyDocs, newerDocsCopy, olderDownloadsCopy),
          ),
        ),
      ),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.SingleDuplicate
    assertThat(threeMixedOldestDistinct.body)
      .isEqualTo("2 extra copies (including Download) match Documents · Save 3.8 MB")

    val dupBig = duplicate("dup:big", "BigPolicy.pdf", 4_000_000L)
    val dupSmall = duplicate("dup:small", "Note.pdf", 1_000_000L)
    val batched = InsightNotificationPlanner.plan(
      insights = listOf(dupSmall, dupBig),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.BatchedDuplicates
    assertThat(batched.title).isEqualTo("2 duplicate groups found")
    assertThat(batched.body).isEqualTo("Including BigPolicy.pdf · Free up 4.8 MB")

    val tieA = duplicate("dup:a", "Alpha.pdf", 2_000_000L)
    val tieB = duplicate("dup:b", "Beta.pdf", 2_000_000L)
    val batchedOrder1 = InsightNotificationPlanner.plan(
      insights = listOf(tieB, tieA),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.BatchedDuplicates
    val batchedOrder2 = InsightNotificationPlanner.plan(
      insights = listOf(tieA, tieB),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.BatchedDuplicates
    assertThat(batchedOrder1.body).isEqualTo("Including Alpha.pdf · Free up 3.8 MB")
    assertThat(batchedOrder2.body).isEqualTo(batchedOrder1.body)
  }

  @Test
  fun weeklyDigest_staleOnlyDoesNotRepeatStaleCountInBody() {
    val savings = Insight.StorageSavings(
      id = InsightId("savings:global"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Download/old1.mp4"), DocumentId("Download/old2.mp4")),
      createdAtEpochMillis = nowEpochMillis,
      reclaimableBytes = 0L,
      duplicateGroupCount = 0,
      staleFileCount = 2,
    )

    val digest = InsightNotificationPlanner.plan(
      insights = listOf(savings),
      preferences = UserPreferences(),
      nowEpochMillis = nowEpochMillis,
      zoneId = zoneId,
    ).single() as PlannedNotification.WeeklyStorageDigest
    assertThat(digest.title).isEqualTo("2 large files untouched")
    assertThat(digest.body).isEqualTo("Tap to review and free up space")
  }

  private fun deadline(
    id: String,
    title: String,
    dueDate: LocalDate,
    status: InsightStatus = InsightStatus.NEW,
    notifiedAt: Long? = null,
  ): Insight.Deadline = Insight.Deadline(
    id = InsightId(id),
    status = status,
    documentIds = listOf(DocumentId("Documents/$id.pdf")),
    createdAtEpochMillis = nowEpochMillis - 10_000L,
    notifiedAtEpochMillis = notifiedAt,
    title = title,
    dueDateIso = dueDate.toString(),
    contextSnippet = "Snippet",
  )

  private fun duplicate(
    id: String,
    fileName: String,
    reclaimableBytes: Long,
  ): Insight.Duplicate {
    val keep = DocumentMetadata(
      id = DocumentId("Documents/$fileName"),
      displayName = fileName,
      type = DocumentType.PDF,
      sizeBytes = reclaimableBytes,
      lastModifiedEpochMillis = nowEpochMillis,
    )
    val copy = keep.copy(id = DocumentId("Download/$fileName"))
    return Insight.Duplicate(
      id = InsightId(id),
      status = InsightStatus.NEW,
      createdAtEpochMillis = nowEpochMillis - 5_000L,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = keep.id,
        members = listOf(keep, copy),
      ),
    )
  }
}
