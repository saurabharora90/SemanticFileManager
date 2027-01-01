package dev.bongballe.features.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.DocumentCatalogRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.Citation
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchHit
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.model.UserPreferences
import dev.bongballe.libs.screenshot.setContentWithTheme
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
  fun results_hidesAskChipWhenNoContentHitsExist() {
    val state = SearchUiState(
      query = "unknown-term",
      llmAvailability = LlmAvailability.Ready("gemini-nano"),
      contentHits = emptyList(),
      instantHits = emptyList(),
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
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Ask AI", substring = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("Ask on-device AI").assertDoesNotExist()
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
  fun searchBottomSheet_blankLaunchFocusesWithoutCrashAndResetsOnDone() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    var dismissed = false
    val viewModel = SearchViewModel(
      searchRepository = StubSearchRepository(),
      documentCatalogRepository = StubCatalogRepository(),
      documentAskRepository = StubAskRepository(),
      fileStorage = StubFileStorageRepository(),
      userPreferencesRepository = StubPreferencesRepository(),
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
      searchRepository = StubSearchRepository(),
      documentCatalogRepository = StubCatalogRepository(),
      documentAskRepository = StubAskRepository(),
      fileStorage = StubFileStorageRepository(),
      userPreferencesRepository = StubPreferencesRepository(),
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
  fun zeroQuery_hidesGlobalSuggestionsWhileScopedToCollection() {
    val state = SearchUiState(
      scopedDossierId = "d1",
      scopedDossierName = "Apartment Lease",
      discovery = SearchDiscoverySnapshot(
        searchableDocumentCount = 14,
        searchableImageCount = 6,
        suggestions = listOf(
          SearchSuggestion("Japan Trip", SearchSuggestionSource.COLLECTION),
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
        onSelectSuggestion = {},
        onAskOnDevice = {},
        onOpenDocument = {},
        onDone = {},
      )
    }

    composeTestRule.onNodeWithText("Japan Trip").assertDoesNotExist()
    composeTestRule.onNodeWithText("Try searching inside your files").assertDoesNotExist()
    composeTestRule.onNodeWithText(
      "Searches and asks inside Apartment Lease on-device. Nothing leaves your phone.",
    ).assertIsDisplayed()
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

  private class StubSearchRepository : SearchRepository {
    override suspend fun instantSearch(
      query: String,
      limit: Int,
      dossierId: String?,
    ): List<DocumentMetadata> = emptyList()

    override suspend fun search(
      query: String,
      limit: Int,
      minScore: Float,
      dossierId: String?,
    ): List<SearchHit> = emptyList()

    override fun observeSearchDiscovery(maxSuggestions: Int): Flow<SearchDiscoverySnapshot> = flowOf(
      SearchDiscoverySnapshot(
        searchableDocumentCount = 5,
        searchableImageCount = 2,
        suggestions = listOf(SearchSuggestion("Taxes", SearchSuggestionSource.COLLECTION)),
      ),
    )
  }

  private class StubCatalogRepository : DocumentCatalogRepository {
    override suspend fun getMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata> = emptyMap()
  }

  private class StubAskRepository : DocumentAskRepository {
    override suspend fun checkAvailability(): LlmAvailability = LlmAvailability.Unavailable("Off")
    override suspend fun prepareModel(): LlmAvailability = LlmAvailability.Unavailable("Off")
    override suspend fun ask(question: String, dossierId: String?, maxContextChunks: Int): AskAnswer =
      AskAnswer(answer = "", citations = emptyList(), isGrounded = false)
    override suspend fun compareVersions(previousId: DocumentId, latestId: DocumentId): DocumentComparison =
      error("Unused")
    override suspend fun suggestDossierLabel(documentTitles: List<String>, excerpts: List<String>): String? = null
  }

  private class StubPreferencesRepository : UserPreferencesRepository {
    override val preferences: Flow<UserPreferences> = MutableStateFlow(UserPreferences())
    override suspend fun getPreferences(): UserPreferences = UserPreferences()
    override suspend fun addExcludedDir(relativeDir: String) = Unit
    override suspend fun removeExcludedDir(relativeDir: String) = Unit
    override suspend fun setOcrEnabled(enabled: Boolean) = Unit
    override suspend fun setSmartDossierLabelsEnabled(enabled: Boolean) = Unit
    override suspend fun setDeadlineRemindersEnabled(enabled: Boolean) = Unit
    override suspend fun setDuplicateAlertsEnabled(enabled: Boolean) = Unit
    override suspend fun setWeeklyStorageDigestEnabled(enabled: Boolean) = Unit
    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit
    override suspend fun setLastStorageDigestNotifiedEpochMillis(epochMillis: Long) = Unit
    override suspend fun setHasCompletedFirstSearch(completed: Boolean) = Unit
    override suspend fun setSearchNudgeDismissed(dismissed: Boolean) = Unit
  }

  private class StubFileStorageRepository : FileStorageRepository {
    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = File("/tmp", id.relativePath)
    override suspend fun computeSha256(id: DocumentId): String = "0"
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument = error("Unused")
    override suspend fun restoreDocument(id: DocumentId): Boolean = false
    override suspend fun listTrashedDocuments(): List<TrashedDocument> = emptyList()
    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int = 0
    override suspend fun listDirectory(directory: File): List<File> = emptyList()
    override suspend fun renameFile(file: File, newName: String): File? = file
    override suspend fun moveFile(file: File, targetDirectory: File): File? = file
    override suspend fun copyFile(file: File, targetDirectory: File): File? = file
  }
}
