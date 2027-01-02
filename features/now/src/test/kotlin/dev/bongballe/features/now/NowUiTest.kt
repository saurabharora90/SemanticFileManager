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
  fun searchNudge_heroCompactAndGraduatedEmptyStateDispatchExpectedActions() {
    val openedQueries = mutableListOf<String?>()
    var dismissClicks = 0
    var scanClicks = 0
    val heroState = NowUiState(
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
    var uiState by mutableStateOf(heroState)

    composeTestRule.setContentWithTheme {
      NowScreenContent(
        uiState = uiState,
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

    // Compact search nudge with existing feed content.
    composeTestRule.runOnIdle {
      uiState = heroState.copy(
        searchNudge = heroState.searchNudge?.copy(
          suggestions = listOf(SearchSuggestion(query = "receipt", source = SearchSuggestionSource.OCR_IMAGE)),
          isCompact = true,
        ),
        deadlines = listOf(sampleDeadline("deadline:lease", "Sign apartment lease")),
      )
    }
    composeTestRule.onNodeWithText("Sign apartment lease").assertIsDisplayed()
    composeTestRule.onNodeWithText("receipt").performClick()
    composeTestRule.onNodeWithText("Scan now").performClick()
    assertThat(openedQueries).containsExactly("wifi password", null, "receipt").inOrder()
    assertThat(scanClicks).isEqualTo(2)

    // Graduated empty state displays suggestion chips, and status card handles deferred scan.
    composeTestRule.runOnIdle {
      uiState = NowUiState(
        loaded = true,
        indexProgress = IndexProgress.Completed(
          indexedCount = 10,
          skippedCount = 0,
          removedCount = 0,
          deferredCameraCount = 47,
        ),
        emptyStateSuggestions = listOf(
          SearchSuggestion(query = "warranty", source = SearchSuggestionSource.DOCUMENT),
        ),
      )
    }
    composeTestRule.onNodeWithText("Scan photos now").performClick()
    composeTestRule.onNodeWithText("All caught up").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("warranty").performScrollTo().performClick()
    assertThat(scanClicks).isEqualTo(3)
    assertThat(openedQueries.last()).isEqualTo("warranty")
  }

  @Test
  fun nowScreen_focusInsightIdScrollsToHighlightedDeadline() {
    val deadlines = (0 until 8).map { idx ->
      sampleDeadline("deadline:$idx", "Task $idx", isHighlighted = idx == 7)
    }
    var uiState by mutableStateOf(NowUiState(loaded = true, deadlines = deadlines))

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
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread {
      uiState = uiState.copy(focusInsightId = "deadline:7")
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Task 7").assertIsDisplayed()
  }

  private fun sampleDeadline(
    id: String,
    title: String,
    isHighlighted: Boolean = false,
  ): NowDeadlineCardUiModel = NowDeadlineCardUiModel(
    insightId = InsightId(id),
    title = title,
    dueDateIso = "2026-11-15",
    monthShort = "NOV",
    dayOfMonth = "15",
    relativeDuePhrase = "In 2 weeks",
    documentId = DocumentId("Documents/$id.pdf"),
    sourceFileName = "$id.pdf",
    sourceType = DocumentType.PDF,
    contextSnippet = "Due Nov 15",
    isHighlighted = isHighlighted,
  )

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
