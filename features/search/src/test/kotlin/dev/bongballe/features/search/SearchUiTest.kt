package dev.bongballe.features.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.A2uiAction
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.A2uiComparisonRow
import dev.bongballe.libs.model.A2uiTimelineItem
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.Citation
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.screenshot.setContentWithTheme
import dev.bongballe.libs.testing.fakes.FakeDocumentAskRepository
import dev.bongballe.libs.testing.fakes.FakeDocumentCatalogRepository
import dev.bongballe.libs.testing.fakes.FakeFileStorageRepository
import dev.bongballe.libs.testing.fakes.FakeSearchRepository
import dev.bongballe.libs.testing.fakes.FakeUserPreferencesRepository
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class SearchUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun zeroQuery_showsSuggestionsWithOcrBadgeAndDispatchesSelection() {
    var selected: String? = null
    val state = SearchUiState(
      discovery = SearchDiscoverySnapshot(
        searchableDocumentCount = 14,
        searchableImageCount = 6,
        suggestions = listOf(
          SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
          SearchSuggestion("password", SearchSuggestionSource.OCR_IMAGE),
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = state,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = { selected = it },
        onAskOnDevice = {},
        onOpenDocument = {},
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("OCR").assertIsDisplayed()
    composeTestRule.onNodeWithText("images", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("password").performClick()
    assertThat(selected).isEqualTo("password")
  }

  @Test
  fun resultsAndAsk_dispatchesAskAndCitationAndDocumentClicks() {
    val pdfId = DocumentId("Documents/espresso-manual.pdf")
    val imgId = DocumentId("Screenshots/espresso-receipt.jpg")
    val txtId = DocumentId("Downloads/espresso-notes.txt")
    var openedDoc: DocumentId? = null
    var askClicked = false

    val state = SearchUiState(
      query = "espresso",
      llmAvailability = LlmAvailability.Ready("gemini-nano"),
      contentHits = listOf(
        SearchResultItemUiModel(
          documentId = pdfId,
          displayName = "espresso-manual.pdf",
          documentType = DocumentType.PDF,
          sourceLabel = "Documents",
          pageNumber = 4,
          snippet = "24-month limited warranty covers boiler.",
          isContentMatch = true,
          sizeBytes = 3_200L,
        ),
        SearchResultItemUiModel(
          documentId = imgId,
          displayName = "espresso-receipt.jpg",
          documentType = DocumentType.IMAGE,
          sourceLabel = "Screenshots",
          pageNumber = 1,
          snippet = "Receipt espresso order 489.",
          isContentMatch = true,
          sizeBytes = 620L,
        ),
      ),
      instantHits = listOf(
        SearchResultItemUiModel(
          documentId = txtId,
          displayName = "espresso-notes.txt",
          documentType = DocumentType.TEXT,
          sourceLabel = "Downloads",
          pageNumber = null,
          snippet = null,
          isContentMatch = false,
          sizeBytes = 512L,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = state,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = {},
        onAskOnDevice = { askClicked = true },
        onOpenDocument = { openedDoc = it },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Page 4").assertIsDisplayed()
    composeTestRule.onNodeWithText("OCR").assertIsDisplayed()
    composeTestRule.onNodeWithText("Ask AI about these 2 files").performClick()
    assertThat(askClicked).isTrue()

    composeTestRule.onNodeWithText("espresso-receipt.jpg").performClick()
    assertThat(openedDoc).isEqualTo(imgId)
  }

  @Test
  fun askAnswerAndScope_rendersSummaryOnlyCardAndDispatchesActions() {
    val leaseId = DocumentId("Documents/Lease_2027_Renewal.pdf")
    var openedDoc: DocumentId? = null
    var scopeCleared = false
    var queryCleared = false

    val stateWithAnswer = SearchUiState(
      query = "When does lease renew?",
      scopedDossierId = "d1",
      scopedDossierName = "Apartment Lease",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Your lease renewal signature is due Nov 15.",
          cards = listOf(
            A2uiCard.Summary(
              title = "Renewal Summary",
              summary = "Sign before Nov 15 to lock in the current monthly rate.",
              highlights = emptyList(),
            ),
          ),
          citations = listOf(
            Citation(1, leaseId, "Lease_2027_Renewal.pdf", pageNumber = 2, excerpt = "Nov 15"),
          ),
          isGrounded = true,
        ),
      ),
      contentHits = listOf(
        SearchResultItemUiModel(
          documentId = leaseId,
          displayName = "Lease_2027_Renewal.pdf",
          documentType = DocumentType.PDF,
          sourceLabel = "Documents",
          pageNumber = 2,
          snippet = "Renewal signature requested before Nov 15.",
          isContentMatch = true,
          sizeBytes = 1_850_000L,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = stateWithAnswer,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = { queryCleared = true },
        onClearScope = { scopeCleared = true },
        onSelectSuggestion = {},
        onAskOnDevice = {},
        onOpenDocument = { openedDoc = it },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Sign before Nov 15 to lock in the current monthly rate.").assertIsDisplayed()
    composeTestRule.onNodeWithText("Matching files (1)").assertIsDisplayed()
    composeTestRule.onNodeWithText("In: Apartment Lease").performClick()
    assertThat(scopeCleared).isTrue()

    composeTestRule.onNodeWithContentDescription("Clear search").performClick()
    assertThat(queryCleared).isTrue()

    composeTestRule.onNodeWithText("Lease_2027_Renewal.pdf · p.2").performClick()
    assertThat(openedDoc).isEqualTo(leaseId)
  }

  @Test
  fun askAnswer_rendersAllA2uiCardTypesAndDispatchesActions() {
    val prevId = DocumentId("Documents/lease_2025.pdf")
    val latestId = DocumentId("Documents/lease_2026.pdf")
    val dispatched = mutableListOf<A2uiAction>()

    val openAction = A2uiAction.OpenDocument(latestId, pageNumber = 2, label = "Open p.2")
    val reminderAction = A2uiAction.AddDeadlineReminder(
      title = "Sign renewal",
      dueDateIso = "2026-11-15",
      documentId = latestId,
      label = "Add to calendar",
    )
    val compareAction = A2uiAction.CompareDocuments(prevId, latestId, label = "Compare versions")
    val shareCleanAction = A2uiAction.RedactAndShare(latestId, label = "Share clean")

    val state = SearchUiState(
      query = "How did my lease change?",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "Rent rose from $2,250 to $2,400 [1, 2].",
          cards = listOf(
            A2uiCard.Summary(
              title = "Summary heading",
              summary = "Two changes found.",
              highlights = listOf("Parking unchanged"),
              actions = listOf(openAction),
            ),
            A2uiCard.FactCallout(
              title = "Monthly rent",
              value = "$2,400",
              subtitle = "Starts Jan 2027",
              actions = listOf(shareCleanAction),
            ),
            A2uiCard.Timeline(
              title = "Key dates",
              items = listOf(A2uiTimelineItem("Nov 15, 2026", "Sign renewal", isoDate = "2026-11-15")),
              actions = listOf(reminderAction),
            ),
            A2uiCard.ComparisonTable(
              title = "Lease diff",
              columnA = "2025",
              columnB = "2026",
              rows = listOf(A2uiComparisonRow("Rent", "$2,250", "$2,400")),
              actions = listOf(compareAction),
            ),
          ),
          citations = listOf(
            Citation(1, prevId, "lease_2025.pdf", pageNumber = 1, excerpt = "$2,250"),
            Citation(2, latestId, "lease_2026.pdf", pageNumber = 2, excerpt = "$2,400"),
          ),
          isGrounded = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = state,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = {},
        onAskOnDevice = {},
        onOpenDocument = {},
        onAction = { dispatched.add(it) },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Summary heading").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Open p.2").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Monthly rent").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Share clean").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Sign renewal").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Add to calendar").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Lease diff").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Compare versions").performScrollTo().performClick()

    assertThat(dispatched).containsExactly(openAction, shareCleanAction, reminderAction, compareAction).inOrder()
  }

  @Test
  fun askAnswer_disablesCompareChipWhileComparisonLoading() {
    val prevId = DocumentId("Documents/lease_2025.pdf")
    val latestId = DocumentId("Documents/lease_2026.pdf")
    var dispatchedCount = 0

    val state = SearchUiState(
      query = "Compare my leases",
      askState = SearchAskUiState(
        answer = AskAnswer(
          answer = "See lease changes below.",
          cards = listOf(
            A2uiCard.ComparisonTable(
              title = "Lease diff",
              columnA = "2025",
              columnB = "2026",
              rows = listOf(A2uiComparisonRow("Rent", "$2,250", "$2,400")),
              actions = listOf(
                A2uiAction.CompareDocuments(prevId, latestId, label = "Compare versions"),
              ),
            ),
          ),
          citations = emptyList(),
          isGrounded = true,
        ),
        comparisonState = SearchComparisonUiState(isLoading = true),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = state,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = {},
        onAskOnDevice = {},
        onOpenDocument = {},
        onAction = { dispatchedCount++ },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Compare versions").performScrollTo().assertIsNotEnabled()
    composeTestRule.onNodeWithText("Compare versions").performClick()
    assertThat(dispatchedCount).isEqualTo(0)
  }

  @Test
  fun searchBottomSheet_blankLaunchFocusesWithoutCrashAndResetsOnDone() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    var dismissed = false
    val viewModel = SearchViewModel(
      searchRepository = FakeSearchRepository(initialDiscovery = sampleDiscovery()),
      documentCatalogRepository = FakeDocumentCatalogRepository(),
      documentAskRepository = FakeDocumentAskRepository(),
      fileStorage = FakeFileStorageRepository(),
      userPreferencesRepository = FakeUserPreferencesRepository(),
      appScope = appScope,
      ioDispatcher = Dispatchers.Unconfined,
      debounceMillis = 0L,
      autoLoad = true,
    )

    try {
      composeTestRule.setContentWithTheme {
        SearchBottomSheet(
          launchRequest = SearchLaunchRequest(id = 1L, initialQuery = ""),
          onDismissRequest = { dismissed = true },
          viewModel = viewModel,
        )
      }
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithText("Done").assertIsDisplayed().performClick()
      composeTestRule.waitForIdle()

      assertThat(dismissed).isTrue()
      assertThat(viewModel.uiState.value.isZeroQuery).isTrue()
    } finally {
      appScope.cancel()
    }
  }

  @Test
  fun searchBottomSheet_defersFocusUntilSheetExpands() {
    composeTestRule.mainClock.autoAdvance = false
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val viewModel = SearchViewModel(
      searchRepository = FakeSearchRepository(initialDiscovery = sampleDiscovery()),
      documentCatalogRepository = FakeDocumentCatalogRepository(),
      documentAskRepository = FakeDocumentAskRepository(),
      fileStorage = FakeFileStorageRepository(),
      userPreferencesRepository = FakeUserPreferencesRepository(),
      appScope = appScope,
      ioDispatcher = Dispatchers.Unconfined,
      debounceMillis = 0L,
      autoLoad = true,
    )

    try {
      composeTestRule.setContent {
        SemanticFileManagerTheme(dynamicColor = false) {
          SearchBottomSheet(
            launchRequest = SearchLaunchRequest(id = 1L, initialQuery = ""),
            onDismissRequest = {},
            viewModel = viewModel,
          )
        }
      }
      composeTestRule.mainClock.advanceTimeBy(50L)
      composeTestRule.onNode(hasSetTextAction()).assertIsNotFocused()

      composeTestRule.mainClock.autoAdvance = true
      composeTestRule.waitForIdle()
      composeTestRule.onNode(hasSetTextAction()).assertIsFocused()
    } finally {
      composeTestRule.mainClock.autoAdvance = true
      appScope.cancel()
    }
  }

  @Test
  fun searchLaunchRequestSaver_restoresNullAndScopedRequests() {
    val restorationTester = StateRestorationTester(composeTestRule)
    var current: SearchLaunchRequest? = null
    lateinit var setter: (SearchLaunchRequest?) -> Unit
    val scopedRequest = SearchLaunchRequest(
      id = 7L,
      initialQuery = "lease",
      dossierId = "d1",
      dossierName = "Apartment Lease",
    )

    restorationTester.setContent {
      var savedRequest by rememberSaveable(stateSaver = SearchLaunchRequestSaver) {
        mutableStateOf<SearchLaunchRequest?>(null)
      }
      current = savedRequest
      setter = { savedRequest = it }
    }

    composeTestRule.runOnIdle { setter(scopedRequest) }
    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.runOnIdle { assertThat(current).isEqualTo(scopedRequest) }

    composeTestRule.runOnIdle { setter(null) }
    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.runOnIdle { assertThat(current).isNull() }
  }

  @Test
  fun highlightQueryTerms_matchesCaseInsensitivelyIgnoresShortTermsAndEscapesRegex() {
    val empty = highlightQueryTerms("Lease due (soon)", "  a  ", Color.Yellow, Color.Black)
    assertThat(empty.spanStyles).isEmpty()

    val blank = highlightQueryTerms("Lease due (soon)", "   ", Color.Yellow, Color.Black)
    assertThat(blank.spanStyles).isEmpty()

    val highlighted =
      highlightQueryTerms("Lease $100.00 and LEASE (2026)", "lease $100.00 x", Color.Yellow, Color.Black)
    val matchedTexts = highlighted.spanStyles.map { highlighted.text.substring(it.start, it.end) }
    assertThat(matchedTexts).containsExactly("Lease", "$100.00", "LEASE").inOrder()
  }

  @Test
  fun searchInputHeader_typingClearAndDoneDispatchExpectedCallbacks() {
    val changes = mutableListOf<String>()
    var cleared = 0
    var done = 0

    composeTestRule.setContentWithTheme {
      SearchInputHeader(
        query = "",
        queryRevision = 0L,
        scopedDossierName = null,
        onQueryChange = { changes.add(it) },
        onSubmitQuery = {},
        onClearQuery = { cleared++ },
        onClearScope = {},
        onDone = { done++ },
      )
    }

    composeTestRule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
    composeTestRule.onNode(hasSetTextAction()).performTextInput("tax")
    composeTestRule.waitForIdle()
    assertThat(changes).contains("tax")

    composeTestRule.onNodeWithContentDescription("Clear search").assertIsDisplayed().performClick()
    assertThat(cleared).isEqualTo(1)

    composeTestRule.onNodeWithText("Done").performClick()
    assertThat(done).isEqualTo(1)
  }

  @Test
  fun searchSheetContent_displaysAndDismissesImageViewer() {
    var uiState by mutableStateOf(
      SearchUiState(
        imageViewer = SearchImageViewerState(
          items = listOf(
            SfmImageViewerItem(
              key = "Screenshots/receipt.jpg",
              file = null,
              displayName = "receipt.jpg",
              subtitle = "620 B · Screenshots",
            ),
          ),
          initialKey = "Screenshots/receipt.jpg",
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      SearchSheetContent(
        uiState = uiState,
        onQueryChange = {},
        onSubmitQuery = {},
        onClearQuery = {},
        onClearScope = {},
        onSelectSuggestion = {},
        onAskOnDevice = {},
        onOpenDocument = {},
        onDismissImageViewer = { uiState = uiState.copy(imageViewer = null) },
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("receipt.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Close").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("receipt.jpg").assertDoesNotExist()
  }

  private fun sampleDiscovery(): SearchDiscoverySnapshot = SearchDiscoverySnapshot(
    searchableDocumentCount = 5,
    searchableImageCount = 2,
    suggestions = listOf(SearchSuggestion("Taxes", SearchSuggestionSource.COLLECTION)),
  )
}
