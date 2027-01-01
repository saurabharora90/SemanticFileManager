package dev.bongballe.libs.base

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DuplicateKind
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Test

class FormattersTest {

  private val nowMillis = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()

  @Test
  fun formatByteSize_formatsExpectedUnits() {
    assertThat(formatByteSize(-10L, Locale.US)).isEqualTo("0 B")
    assertThat(formatByteSize(512L, Locale.US)).isEqualTo("512 B")
    assertThat(formatByteSize(1_536L, Locale.US)).isEqualTo("1.5 KB")
    assertThat(formatByteSize(120L * 1_024L, Locale.US)).isEqualTo("120 KB")
    assertThat(formatByteSize(3L * 1_024L * 1_024L, Locale.US)).isEqualTo("3.0 MB")
    assertThat(formatByteSize(2L * 1_024L * 1_024L * 1_024L, Locale.US)).isEqualTo("2.0 GB")
    assertThat(formatByteSize(1_536L, Locale.FRANCE)).isEqualTo("1,5 KB")
  }

  @Test
  fun formatDueDateMonthDay_andRelativeDuePhrase_handleAllRanges() {
    assertThat(formatDueDateMonthDay("2026-11-15", Locale.US)).isEqualTo("NOV" to "15")
    assertThat(formatDueDateMonthDay("2026-02-15", Locale.FRANCE)?.first).startsWith("FÉV")
    assertThat(formatDueDateMonthDay("not-a-date", Locale.US)).isNull()

    assertThat(formatRelativeDuePhrase("2026-12-28", nowMillis, ZoneOffset.UTC)).isNull()
    assertThat(formatRelativeDuePhrase("2024-01-15", nowMillis, ZoneOffset.UTC)).isNull()
    assertThat(formatRelativeDuePhrase("2026-12-30", nowMillis, ZoneOffset.UTC)).isEqualTo("Due today")
    assertThat(formatRelativeDuePhrase("2026-12-31", nowMillis, ZoneOffset.UTC)).isEqualTo("Due tomorrow")
    assertThat(formatRelativeDuePhrase("2027-01-05", nowMillis, ZoneOffset.UTC)).isEqualTo("In 6 days")
    assertThat(formatRelativeDuePhrase("2027-01-20", nowMillis, ZoneOffset.UTC)).isEqualTo("In 3 weeks")
    assertThat(formatRelativeDuePhrase("2027-04-15", nowMillis, ZoneOffset.UTC)).isEqualTo("Apr 15")
    assertThat(formatRelativeDuePhrase("invalid", nowMillis, ZoneOffset.UTC)).isNull()
  }

  @Test
  fun formatDeadlineBadge_matchesWindowRules() {
    assertThat(formatDeadlineBadge("2026-12-29", nowMillis, ZoneOffset.UTC)).isNull()
    assertThat(formatDeadlineBadge("2024-01-15", nowMillis, ZoneOffset.UTC)).isNull()
    assertThat(formatDeadlineBadge("2026-12-30", nowMillis, ZoneOffset.UTC)).isEqualTo("Due today")
    assertThat(formatDeadlineBadge("2027-01-11", nowMillis, ZoneOffset.UTC)).isEqualTo("Due in 12d")
    assertThat(formatDeadlineBadge("2027-04-15", nowMillis, ZoneOffset.UTC)).isNull()
  }

  @Test
  fun deadlinePredicatesAndRedundancy_enforceDateBoundsAndNormalizedEquality() {
    val today = java.time.LocalDate.of(2026, 12, 30)
    assertThat(parseDeadlineDateOrNull("2026-12-30")).isEqualTo(today)
    assertThat(parseDeadlineDateOrNull("not-a-date")).isNull()

    assertThat(isFutureOrTodayDeadline("2026-12-29", today)).isFalse()
    assertThat(isFutureOrTodayDeadline("2026-12-30", today)).isTrue()
    assertThat(isFutureOrTodayDeadline("2027-05-01", today)).isTrue()
    assertThat(isFutureOrTodayDeadline("bad", today)).isFalse()

    assertThat(isUpcomingDeadline("2026-12-29", today)).isFalse()
    assertThat(isUpcomingDeadline("2026-12-30", today)).isTrue()
    assertThat(isUpcomingDeadline(today.plusDays(60).toString(), today)).isTrue()
    assertThat(isUpcomingDeadline(today.plusDays(61).toString(), today)).isFalse()
    assertThat(isUpcomingDeadline("bad", today)).isFalse()

    assertThat(isRedundantDeadlineSubtitle("Payment due", "  payment due.  ")).isTrue()
    assertThat(isRedundantDeadlineSubtitle("Payment due", "PAYMENT DUE!:")).isTrue()
    assertThat(isRedundantDeadlineSubtitle("Payment due", "   ")).isTrue()
    assertThat(isRedundantDeadlineSubtitle("Pacific Power · Payment due", "Amount Due: \$84.20")).isFalse()
  }

  @Test
  fun deriveSourceLabel_returnsGenericLeafParentFolderOrStorage() {
    assertThat(deriveSourceLabel("Android/media/com.whatsapp/WhatsApp/Media/Doc.pdf")).isEqualTo("Media")
    assertThat(deriveSourceLabel("Download/Telegram/statement.pdf")).isEqualTo("Telegram")
    assertThat(deriveSourceLabel("Android/media/org.thoughtcrime.securesms/Signal/id.jpg")).isEqualTo("Signal")
    assertThat(deriveSourceLabel("DCIM/Screenshots/receipt.png")).isEqualTo("Screenshots")
    assertThat(deriveSourceLabel("DCIM/Camera/IMG_001.jpg")).isEqualTo("Camera")
    assertThat(deriveSourceLabel("Download/lease.pdf")).isEqualTo("Download")
    assertThat(deriveSourceLabel("Documents/Taxes/2026.pdf")).isEqualTo("Taxes")
    assertThat(deriveSourceLabel("notes.txt")).isEqualTo("Storage")
  }

  @Test
  fun formatDuplicateLocationLabels_disambiguatesGenericallyWithoutCollisions() {
    val distinctRoots = listOf(
      "Documents/a.pdf",
      "Download/a.pdf",
      "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.pdf",
    )
    assertThat(formatDuplicateLocationLabels(distinctRoots)).containsExactlyEntriesIn(
      mapOf(
        "Documents/a.pdf" to "Documents",
        "Download/a.pdf" to "Download",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.pdf" to "WhatsApp Documents",
      ),
    )

    val docSubfolders = listOf("Documents/2025/policy.pdf", "Documents/2026/policy.pdf")
    assertThat(formatDuplicateLocationLabels(docSubfolders)).containsExactlyEntriesIn(
      mapOf(
        "Documents/2025/policy.pdf" to "Documents/2025",
        "Documents/2026/policy.pdf" to "Documents/2026",
      ),
    )

    val docRootAndSubfolder = listOf("Documents/2025/policy.pdf", "Documents/policy.pdf")
    assertThat(formatDuplicateLocationLabels(docRootAndSubfolder)).containsExactlyEntriesIn(
      mapOf(
        "Documents/2025/policy.pdf" to "Documents/2025",
        "Documents/policy.pdf" to "Documents",
      ),
    )

    val downloadAndDownloads = listOf("Download/a.pdf", "Downloads/a.pdf")
    assertThat(formatDuplicateLocationLabels(downloadAndDownloads)).containsExactlyEntriesIn(
      mapOf(
        "Download/a.pdf" to "Download",
        "Downloads/a.pdf" to "Downloads",
      ),
    )

    val deepSharedAncestor = listOf(
      "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.pdf",
      "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Sent/a.pdf",
    )
    assertThat(formatDuplicateLocationLabels(deepSharedAncestor)).containsExactlyEntriesIn(
      mapOf(
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.pdf" to "WhatsApp Documents",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Sent/a.pdf" to "WhatsApp Documents/Sent",
      ),
    )

    val collidingDeepSuffixes = listOf(
      "WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg",
      "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg",
    )
    assertThat(formatDuplicateLocationLabels(collidingDeepSuffixes)).containsExactlyEntriesIn(
      mapOf(
        "WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg" to "WhatsApp/Media/WhatsApp Images",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg" to
          "com.whatsapp/…/WhatsApp Images",
      ),
    )

    val sameFolder = listOf("Download/a.pdf", "Download/a (1).pdf")
    assertThat(formatDuplicateLocationLabels(sameFolder)).containsExactlyEntriesIn(
      mapOf(
        "Download/a.pdf" to "Download",
        "Download/a (1).pdf" to "Download",
      ),
    )

    val rootAndSubfolder = listOf("notes.txt", "Documents/notes.txt")
    assertThat(formatDuplicateLocationLabels(rootAndSubfolder)).containsExactlyEntriesIn(
      mapOf(
        "notes.txt" to "Storage",
        "Documents/notes.txt" to "Documents",
      ),
    )

    val compactionCollision = listOf("A/X/Y/Leaf/f.jpg", "A/Z/W/Leaf/f.jpg")
    val compactionLabels = formatDuplicateLocationLabels(compactionCollision)
    assertThat(compactionLabels).containsExactlyEntriesIn(
      mapOf(
        "A/X/Y/Leaf/f.jpg" to "A/X/Y/Leaf",
        "A/Z/W/Leaf/f.jpg" to "A/Z/W/Leaf",
      ),
    )

    assertThat(formatDuplicateLocationLabels(listOf("a.jpg", "Storage/a.jpg"))).containsExactlyEntriesIn(
      mapOf(
        "a.jpg" to "Internal storage",
        "Storage/a.jpg" to "Storage",
      ),
    )

    assertThat(
      formatDuplicateLocationLabels(listOf("a.jpg", "Storage/a.jpg", "Internal storage/a.jpg")),
    ).containsExactlyEntriesIn(
      mapOf(
        "a.jpg" to "Storage root",
        "Storage/a.jpg" to "Storage",
        "Internal storage/a.jpg" to "Internal storage",
      ),
    )
  }

  @Test
  fun formatDuplicateGroupRationale_exactNormalizesSlashesAndCountsDistinctFolders() {
    val twoFolders = formatDuplicateGroupRationale(
      DuplicateKind.EXACT,
      listOf("Documents/policy.pdf", "Download/policy.pdf"),
    )
    val sameFolder = formatDuplicateGroupRationale(
      DuplicateKind.EXACT,
      listOf("Download/a.pdf", "Download/a (1).pdf"),
    )
    val mixedSlashes = formatDuplicateGroupRationale(
      DuplicateKind.EXACT,
      listOf("Documents\\2026\\a.pdf", "Documents/2026/a (1).pdf"),
    )

    assertThat(twoFolders).contains("2")
    assertThat(twoFolders).isNotEqualTo(sameFolder)
    assertThat(mixedSlashes).isEqualTo(sameFolder)
  }

  @Test
  fun formatSearchableInventorySummary_handlesSingularPluralAndZeroCounts() {
    assertThat(formatSearchableInventorySummary(0, 0)).isEmpty()
    assertThat(formatSearchableInventorySummary(1, 0)).isEqualTo("1 PDF or doc")
    assertThat(formatSearchableInventorySummary(12, 0)).isEqualTo("12 PDFs & docs")
    assertThat(formatSearchableInventorySummary(0, 1)).isEqualTo("1 image")
    assertThat(formatSearchableInventorySummary(0, 5)).isEqualTo("5 images")
    assertThat(formatSearchableInventorySummary(38, 14)).isEqualTo("38 PDFs & docs and 14 images")
    assertThat(formatSearchableInventorySummary(1, 1)).isEqualTo("1 PDF or doc and 1 image")
  }
}
