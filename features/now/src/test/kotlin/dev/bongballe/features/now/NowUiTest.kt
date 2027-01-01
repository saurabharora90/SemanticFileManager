package dev.bongballe.features.now

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class NowUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun nowScreen_triggersCalendarSourceDismissReviewAndDossierActions() {
    val deadlineId = InsightId("deadline:lease")
    val leaseDoc = DocumentId("Documents/Lease_2027.pdf")
    var calendarClicked = false
    var dismissedId: InsightId? = null
    val openedDocs = mutableListOf<DocumentId>()
    var reviewClicked = false
    var openedDossierId: String? = null
    var seeAllClicked = false

    val state = NowUiState(
      loaded = true,
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = deadlineId,
          title = "Sign apartment lease",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = leaseDoc,
          sourceFileName = "Lease_2027.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "Due Nov 15",
          isHighlighted = false,
        ),
      ),
      storageSavings = NowStorageSavingsUiModel(
        insightId = InsightId("savings:global"),
        reclaimableBytes = 12L * 1_024L * 1_024L,
        duplicateGroupCount = 2,
        staleFileCount = 1,
        topDuplicateFileName = "Policy.pdf",
        topDuplicateLocations = "WhatsApp & Documents · +1 more",
        topDuplicateType = DocumentType.PDF,
      ),
      dossiers = listOf(
        NowDossierCardUiModel(
          id = "dos-apt",
          name = "Apartment",
          fileCount = 4,
          isPinned = true,
          hasActiveAlert = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = { calendarClicked = true },
        onOpenDocument = { openedDocs.add(it) },
        onDismissDeadline = { dismissedId = it },
        onReviewCleanup = { reviewClicked = true },
        onOpenDossier = { openedDossierId = it },
        onSeeAllDossiers = { seeAllClicked = true },
      )
    }

    composeTestRule.onNodeWithText("Add to calendar").performClick()
    assertThat(calendarClicked).isTrue()

    composeTestRule.onNodeWithText("Lease_2027.pdf").performClick()
    assertThat(openedDocs).contains(leaseDoc)

    composeTestRule.onNodeWithText("Ignore").performClick()
    assertThat(dismissedId).isEqualTo(deadlineId)

    composeTestRule.onNodeWithText("Review & clean").performScrollTo().performClick()
    assertThat(reviewClicked).isTrue()

    composeTestRule.onNodeWithText("Apartment").performScrollTo().performClick()
    assertThat(openedDossierId).isEqualTo("dos-apt")

    composeTestRule.onNodeWithText("See all").performScrollTo().performClick()
    assertThat(seeAllClicked).isTrue()
  }

  @Test
  fun deadlineCard_omitsRedundantSubtitleMatchingTitle() {
    val state = NowUiState(
      loaded = true,
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = InsightId("deadline:dup-sub"),
          title = "Payment due",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = DocumentId("Documents/bill.pdf"),
          sourceFileName = "bill.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "payment due.",
          isHighlighted = false,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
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

    composeTestRule.onNodeWithText("Payment due").assertIsDisplayed()
    composeTestRule.onNodeWithText("payment due.").assertDoesNotExist()
  }

  @Test
  fun indexStatusCard_triggersScanPhotosNowCallback() {
    var scanClicks = 0
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(
        indexedCount = 12,
        skippedCount = 3,
        removedCount = 0,
        deferredCameraCount = 47,
        pendingOcrModelCount = 2,
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = { scanClicks++ },
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
      )
    }

    composeTestRule.onNodeWithText("Scan photos now").performClick()
    assertThat(scanClicks).isEqualTo(1)
  }

  @Test
  fun indexingWithoutInsights_gatesEnableNotificationsActionAndDispatchesCallbacks() {
    var notificationsEnabled by mutableStateOf(true)
    var enableClicks = 0
    var exploreClicks = 0
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(processedCount = 12, totalCount = 40, currentDocumentName = "a.pdf"),
    )

    composeTestRule.setContentWithTheme {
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
        notificationsEnabled = notificationsEnabled,
        onEnableNotifications = { enableClicks++ },
        onExploreFiles = { exploreClicks++ },
      )
    }

    composeTestRule.onNodeWithText("Enable notifications").assertDoesNotExist()
    composeTestRule.onNodeWithText("Explore files").performClick()
    assertThat(exploreClicks).isEqualTo(1)

    composeTestRule.runOnIdle { notificationsEnabled = false }
    composeTestRule.onNodeWithText("Enable notifications").performClick()
    composeTestRule.onNodeWithText("Explore files").performClick()
    assertThat(enableClicks).isEqualTo(1)
    assertThat(exploreClicks).isEqualTo(2)
  }

  @Test
  fun indexingWithExistingInsights_keepsInsightsVisible() {
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Indexing(processedCount = 3, totalCount = 10, currentDocumentName = "new.pdf"),
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = InsightId("deadline:lease"),
          title = "Sign apartment lease",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = DocumentId("Documents/Lease_2027.pdf"),
          sourceFileName = "Lease_2027.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "Due Nov 15",
          isHighlighted = false,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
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

    composeTestRule.onNodeWithText("Explore files").assertDoesNotExist()
    composeTestRule.onNodeWithText("Sign apartment lease").assertIsDisplayed()
  }

  @Test
  fun readyToSearchHeroCard_triggersChipSearchPrimarySearchDismissAndScanNow() {
    val openedQueries = mutableListOf<String?>()
    var dismissClicks = 0
    var scanClicks = 0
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
          SearchSuggestion(query = "Taxes", source = SearchSuggestionSource.COLLECTION),
          SearchSuggestion(query = "wifi password", source = SearchSuggestionSource.OCR_IMAGE),
          SearchSuggestion(query = "lease renewal", source = SearchSuggestionSource.DOCUMENT),
        ),
        deferredCameraCount = 47,
        isCompact = false,
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = { scanClicks++ },
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
        onOpenSearch = { openedQueries.add(it) },
        onDismissSearchNudge = { dismissClicks++ },
      )
    }

    composeTestRule.onNodeWithText("38 PDFs & docs and 14 images are now searchable by what's inside.")
      .assertIsDisplayed()
    composeTestRule.onNodeWithText("OCR").assertIsDisplayed()
    composeTestRule.onNodeWithText("wifi password").performClick()
    composeTestRule.onNodeWithText("Search your files").performClick()
    composeTestRule.onNodeWithContentDescription("Dismiss").performClick()
    composeTestRule.onNodeWithText("Scan now").performClick()

    assertThat(openedQueries).containsExactly("wifi password", null).inOrder()
    assertThat(dismissClicks).isEqualTo(1)
    assertThat(scanClicks).isEqualTo(1)
  }

  @Test
  fun readyToSearchCompactCard_rendersDeferredScanNowAndOpensSuggestion() {
    val openedQueries = mutableListOf<String?>()
    var scanClicks = 0
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(
        indexedCount = 24,
        skippedCount = 0,
        removedCount = 0,
        deferredCameraCount = 19,
      ),
      searchNudge = NowSearchNudgeUiModel(
        searchableDocumentCount = 18,
        searchableImageCount = 6,
        suggestions = listOf(
          SearchSuggestion(query = "Apartment", source = SearchSuggestionSource.COLLECTION),
          SearchSuggestion(query = "receipt", source = SearchSuggestionSource.OCR_IMAGE),
        ),
        deferredCameraCount = 19,
        isCompact = true,
      ),
      deadlines = listOf(
        NowDeadlineCardUiModel(
          insightId = InsightId("deadline:lease"),
          title = "Sign apartment lease",
          dueDateIso = "2026-11-15",
          monthShort = "NOV",
          dayOfMonth = "15",
          relativeDuePhrase = "In 2 weeks",
          documentId = DocumentId("Documents/Lease_2027.pdf"),
          sourceFileName = "Lease_2027.pdf",
          sourceType = DocumentType.PDF,
          contextSnippet = "Due Nov 15",
          isHighlighted = false,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = state,
        onOpenSettings = {},
        onScanPhotosNow = { scanClicks++ },
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
        onOpenSearch = { openedQueries.add(it) },
      )
    }

    composeTestRule.onNodeWithText("Sign apartment lease").assertIsDisplayed()
    composeTestRule.onNodeWithText("receipt").performClick()
    composeTestRule.onNodeWithText("Scan now").performClick()
    assertThat(openedQueries).containsExactly("receipt")
    assertThat(scanClicks).isEqualTo(1)
  }

  @Test
  fun graduatedEmptyState_displaysSuggestionChipsAndOpensSearch() {
    val openedQueries = mutableListOf<String?>()
    val state = NowUiState(
      loaded = true,
      indexProgress = IndexProgress.Completed(indexedCount = 10, skippedCount = 0, removedCount = 0),
      searchNudge = null,
      emptyStateSuggestions = listOf(
        SearchSuggestion(query = "Taxes", source = SearchSuggestionSource.COLLECTION),
        SearchSuggestion(query = "warranty", source = SearchSuggestionSource.DOCUMENT),
        SearchSuggestion(query = "receipt", source = SearchSuggestionSource.OCR_IMAGE),
      ),
    )

    composeTestRule.setContentWithTheme {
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
        onOpenSearch = { openedQueries.add(it) },
      )
    }

    composeTestRule.onNodeWithText("All caught up").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("warranty").performScrollTo().performClick()
    assertThat(openedQueries).containsExactly("warranty")
  }

  @Test
  fun imageViewer_displaysAndDismisses() {
    var uiState by mutableStateOf(
      NowUiState(
        loaded = true,
        imageViewer = NowImageViewerState(
          items = listOf(
            SfmImageViewerItem(
              key = "DCIM/notice.jpg",
              file = null,
              displayName = "notice.jpg",
              subtitle = "400 KB · Camera",
            ),
          ),
          initialKey = "DCIM/notice.jpg",
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = uiState,
        onOpenSettings = {},
        onScanPhotosNow = {},
        onAddDeadlineToCalendar = {},
        onOpenDocument = {},
        onDismissDeadline = {},
        onReviewCleanup = {},
        onOpenDossier = {},
        onSeeAllDossiers = {},
        onDismissImageViewer = { uiState = uiState.copy(imageViewer = null) },
      )
    }

    composeTestRule.onNodeWithText("notice.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Close").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("notice.jpg").assertDoesNotExist()
  }
}
