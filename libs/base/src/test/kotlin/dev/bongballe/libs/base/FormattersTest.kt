package dev.bongballe.libs.base

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Test

class FormattersTest {

  private val nowMillis = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()

  @Test
  fun formatByteSize_formatsExpectedUnits() {
    assertThat(formatByteSize(-10L)).isEqualTo("0 B")
    assertThat(formatByteSize(512L)).isEqualTo("512 B")
    assertThat(formatByteSize(1_536L)).isEqualTo("1.5 KB")
    assertThat(formatByteSize(120L * 1_024L)).isEqualTo("120 KB")
    assertThat(formatByteSize(3L * 1_024L * 1_024L)).isEqualTo("3.0 MB")
    assertThat(formatByteSize(2L * 1_024L * 1_024L * 1_024L)).isEqualTo("2.0 GB")
  }

  @Test
  fun formatDueDateMonthDay_andRelativeDuePhrase_handleAllRanges() {
    assertThat(formatDueDateMonthDay("2026-11-15")).isEqualTo("NOV" to "15")
    assertThat(formatDueDateMonthDay("not-a-date")).isNull()

    assertThat(formatRelativeDuePhrase("2026-12-28", nowMillis, ZoneOffset.UTC)).isEqualTo("Overdue")
    assertThat(formatRelativeDuePhrase("2026-12-30", nowMillis, ZoneOffset.UTC)).isEqualTo("Due today")
    assertThat(formatRelativeDuePhrase("2026-12-31", nowMillis, ZoneOffset.UTC)).isEqualTo("Due tomorrow")
    assertThat(formatRelativeDuePhrase("2027-01-05", nowMillis, ZoneOffset.UTC)).isEqualTo("In 6 days")
    assertThat(formatRelativeDuePhrase("2027-01-20", nowMillis, ZoneOffset.UTC)).isEqualTo("In 3 weeks")
    assertThat(formatRelativeDuePhrase("2027-04-15", nowMillis, ZoneOffset.UTC)).isEqualTo("Apr 15")
    assertThat(formatRelativeDuePhrase("invalid", nowMillis, ZoneOffset.UTC)).isNull()
  }

  @Test
  fun formatDeadlineBadge_matchesWindowRules() {
    assertThat(formatDeadlineBadge("2026-12-29", nowMillis, ZoneOffset.UTC)).isEqualTo("Overdue")
    assertThat(formatDeadlineBadge("2026-12-30", nowMillis, ZoneOffset.UTC)).isEqualTo("Due today")
    assertThat(formatDeadlineBadge("2027-01-11", nowMillis, ZoneOffset.UTC)).isEqualTo("Due in 12d")
    assertThat(formatDeadlineBadge("2027-04-15", nowMillis, ZoneOffset.UTC)).isNull()
  }

  @Test
  fun deriveSourceLabel_mapsKnownPathsAndFallbacks() {
    assertThat(deriveSourceLabel("Android/media/com.whatsapp/WhatsApp/Media/Doc.pdf")).isEqualTo("WhatsApp")
    assertThat(deriveSourceLabel("Download/Telegram/statement.pdf")).isEqualTo("Telegram")
    assertThat(deriveSourceLabel("Android/media/org.thoughtcrime.securesms/Signal/id.jpg")).isEqualTo("Signal")
    assertThat(deriveSourceLabel("DCIM/Screenshots/receipt.png")).isEqualTo("Screenshots")
    assertThat(deriveSourceLabel("DCIM/Camera/IMG_001.jpg")).isEqualTo("Camera")
    assertThat(deriveSourceLabel("Download/lease.pdf")).isEqualTo("Downloads")
    assertThat(deriveSourceLabel("Documents/Taxes/2026.pdf")).isEqualTo("Documents")
    assertThat(deriveSourceLabel("notes.txt")).isEqualTo("Storage")
  }
}
