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
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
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
  fun now_screen_indexing_notifications_enabled() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(
        processedCount = 18,
        totalCount = 42,
        currentDocumentName = "Lease_2027_Renewal.pdf",
      ),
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
            notificationsEnabled = true,
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun now_screen_indexing_notifications_disabled() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(
        processedCount = 18,
        totalCount = 42,
        currentDocumentName = "Lease_2027_Renewal.pdf",
      ),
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
            notificationsEnabled = false,
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun now_screen_ready_to_search_empty() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(
        indexedCount = 52,
        skippedCount = 0,
        removedCount = 0,
        deferredCameraCount = 47,
      ),
      searchNudge = NowSearchNudgeUiModel(
        searchableDocumentCount = 38,
        searchableImageCount = 14,
        suggestions = listOf(
          SearchSuggestion(query = "Apartment & Lease", source = SearchSuggestionSource.COLLECTION),
          SearchSuggestion(query = "wifi password", source = SearchSuggestionSource.OCR_IMAGE),
          SearchSuggestion(query = "2026 Taxes", source = SearchSuggestionSource.COLLECTION),
          SearchSuggestion(query = "warranty", source = SearchSuggestionSource.DOCUMENT),
        ),
        deferredCameraCount = 47,
        isCompact = false,
      ),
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
  fun now_screen_ready_to_search_populated() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(
        indexedCount = 52,
        skippedCount = 0,
        removedCount = 0,
        deferredCameraCount = 47,
      ),
      searchNudge = NowSearchNudgeUiModel(
        searchableDocumentCount = 38,
        searchableImageCount = 14,
        suggestions = listOf(
          SearchSuggestion(query = "Apartment & Lease", source = SearchSuggestionSource.COLLECTION),
          SearchSuggestion(query = "wifi password", source = SearchSuggestionSource.OCR_IMAGE),
          SearchSuggestion(query = "2026 Taxes", source = SearchSuggestionSource.COLLECTION),
          SearchSuggestion(query = "warranty", source = SearchSuggestionSource.DOCUMENT),
        ),
        deferredCameraCount = 47,
        isCompact = true,
      ),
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
      ),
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
  fun now_screen_graduated_empty() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(indexedCount = 52, skippedCount = 0, removedCount = 0),
      searchNudge = null,
      emptyStateSuggestions = listOf(
        SearchSuggestion(query = "Apartment & Lease", source = SearchSuggestionSource.COLLECTION),
        SearchSuggestion(query = "wifi password", source = SearchSuggestionSource.OCR_IMAGE),
        SearchSuggestion(query = "warranty", source = SearchSuggestionSource.DOCUMENT),
      ),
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
