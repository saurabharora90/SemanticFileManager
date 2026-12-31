package dev.bongballe.features.now

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class NowScreenScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  private val nowEpochMillis: Long = LocalDate.of(2026, 11, 1)
    .atStartOfDay(ZoneId.of("UTC"))
    .toInstant()
    .toEpochMilli()

  @Test
  fun now_screen_populated() {
    val state = NowUiState(
      loaded = true,
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = InsightId("deadline:lease"),
          title = "Sign apartment lease renewal",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = DocumentId("Documents/Lease_2027_Renewal.pdf"),
          sourceFileName = "Lease_2027_Renewal.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "Renewal signature requested before Nov 15.",
          isHighlighted = false,
        ),
      ),
      storageSavings = NowStorageSavingsUiModel(
        insightId = InsightId("savings:global"),
        reclaimableBytes = 64L * 1_024L * 1_024L,
        duplicateGroupCount = 3,
        staleFileCount = 2,
        topDuplicateFileName = "StateFarm_Policy_2026.pdf",
        topDuplicateLocations = "WhatsApp & Documents · +2 more",
        topDuplicateType = DocumentType.PDF,
      ),
      dossiers = listOf(
        NowDossierCardUiModel(
          id = "dos-apt",
          name = "Apartment & Lease",
          fileCount = 8,
          isPinned = true,
          hasActiveAlert = true,
        ),
        NowDossierCardUiModel(
          id = "dos-tax",
          name = "2026 Taxes",
          fileCount = 12,
          isPinned = true,
          hasActiveAlert = false,
        ),
        NowDossierCardUiModel(
          id = "dos-travel",
          name = "Tokyo Trip",
          fileCount = 5,
          isPinned = false,
          hasActiveAlert = false,
        ),
      ),
      recentFiles = listOf(
        NowRecentFileUiModel(
          documentId = DocumentId("WhatsApp/Media/Receipt_Pharmacy.jpg"),
          displayName = "Receipt_Pharmacy.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 620L * 1_024L,
          lastModifiedEpochMillis = nowEpochMillis,
          sourceLabel = "Media",
        ),
        NowRecentFileUiModel(
          documentId = DocumentId("Download/StateFarm_Policy_2026.pdf"),
          displayName = "StateFarm_Policy_2026.pdf",
          type = DocumentType.PDF,
          sizeBytes = 3_800_000L,
          lastModifiedEpochMillis = nowEpochMillis - 86_400_000L,
          sourceLabel = "Download",
        ),
      ),
      nowEpochMillis = nowEpochMillis,
    )

    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          NowScreenContent(
            uiState = state,
            onOpenSettings = {},
            onScanPhotosNow = {},
            onAddDeadlineToCalendar = {},
            onOpenDocument = {},
            onDismissDeadline = {},
            onReviewCleanup = {},
            onOpenDossier = {},
            onSeeAllDossiers = {},
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun now_screen_empty_and_indexing() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(
        indexedCount = 0,
        skippedCount = 0,
        removedCount = 0,
        deferredCameraCount = 47,
      ),
      nowEpochMillis = nowEpochMillis,
    )

    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          NowScreenContent(
            uiState = state,
            onOpenSettings = {},
            onScanPhotosNow = {},
            onAddDeadlineToCalendar = {},
            onOpenDocument = {},
            onDismissDeadline = {},
            onReviewCleanup = {},
            onOpenDossier = {},
            onSeeAllDossiers = {},
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
