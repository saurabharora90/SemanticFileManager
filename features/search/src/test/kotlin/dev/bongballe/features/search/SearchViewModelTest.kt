package dev.bongballe.features.search

import com.google.common.truth.Truth.assertThat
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
import dev.bongballe.libs.testing.fakes.FakeDocumentAskRepository
import dev.bongballe.libs.testing.fakes.FakeDocumentCatalogRepository
import dev.bongballe.libs.testing.fakes.FakeFileStorageRepository
import dev.bongballe.libs.testing.fakes.FakeSearchRepository
import dev.bongballe.libs.testing.fakes.FakeUserPreferencesRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private lateinit var appScope: TestScope
  private lateinit var searchRepo: TestSearchRepository
  private lateinit var catalogRepo: FakeDocumentCatalogRepository
  private lateinit var askRepo: TestAskRepository
  private lateinit var prefsRepo: TestPreferencesRepository
  private lateinit var viewModel: SearchViewModel

  private val pdfId = DocumentId("Documents/espresso-manual.pdf")
  private val imgId = DocumentId("Screenshots/espresso-receipt.jpg")
  private val filenameOnlyId = DocumentId("Downloads/espresso-notes.txt")

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    appScope = TestScope(dispatcher)
    searchRepo = TestSearchRepository(
      discoveryInitial = SearchDiscoverySnapshot(
        searchableDocumentCount = 12,
        searchableImageCount = 8,
        suggestions = listOf(
          SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
          SearchSuggestion("password", SearchSuggestionSource.OCR_IMAGE),
        ),
      ),
      instantByQuery = mapOf(
        "espresso" to listOf(
          metadata(pdfId, "espresso-manual.pdf", DocumentType.PDF, 3_200L),
          metadata(filenameOnlyId, "espresso-notes.txt", DocumentType.TEXT, 512L),
        ),
      ),
      hitsByQuery = mapOf(
        "espresso" to listOf(
          SearchHit(
            documentId = pdfId,
            displayName = "espresso-manual.pdf",
            pageNumber = 4,
            snippet = "24-month limited warranty covers boiler.",
            score = 0.9f,
            documentType = DocumentType.PDF,
          ),
          SearchHit(
            documentId = imgId,
            displayName = "espresso-receipt.jpg",
            pageNumber = 1,
            snippet = "Receipt espresso order 489.",
            score = 0.8f,
            documentType = DocumentType.IMAGE,
          ),
        ),
      ),
    )
    catalogRepo = FakeDocumentCatalogRepository(
      mapOf(
        pdfId to metadata(pdfId, "espresso-manual.pdf", DocumentType.PDF, 3_200L),
        imgId to metadata(imgId, "espresso-receipt.jpg", DocumentType.IMAGE, 620L),
      ),
    )
    askRepo = TestAskRepository()
    prefsRepo = TestPreferencesRepository()
    viewModel = SearchViewModel(
      searchRepository = searchRepo,
      documentCatalogRepository = catalogRepo,
      documentAskRepository = askRepo,
      fileStorage = FakeFileStorageRepository(),
      userPreferencesRepository = prefsRepo,
      appScope = appScope,
      ioDispatcher = dispatcher,
      debounceMillis = 0L,
      autoLoad = true,
    )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun zeroQueryLaunch_loadsDiscoveryAndDoesNotMarkFirstSearch() = runTest(dispatcher) {
    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 1L))
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertThat(state.isZeroQuery).isTrue()
    assertThat(state.discovery.totalSearchableCount).isEqualTo(20)
    assertThat(state.discovery.suggestions).hasSize(2)
    assertThat(prefsRepo.firstSearchWrites).isEqualTo(0)
  }

  @Test
  fun selectSuggestion_runsHybridSearchDeduplicatesInstantHitsAndGraduatesOnce() = runTest(dispatcher) {
    viewModel.onSelectSuggestion("espresso")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertThat(state.isSearching).isFalse()
    assertThat(state.contentHits.map { it.documentId }).containsExactly(pdfId, imgId).inOrder()
    assertThat(state.contentHits.first().sizeBytes).isEqualTo(3_200L)
    assertThat(state.instantHits.map { it.documentId }).containsExactly(filenameOnlyId)
    assertThat(prefsRepo.state.value.hasCompletedFirstSearch).isTrue()
    assertThat(prefsRepo.firstSearchWrites).isEqualTo(1)

    // Subsequent search does not spam DataStore.
    viewModel.onSelectSuggestion("espresso")
    advanceUntilIdle()
    assertThat(prefsRepo.firstSearchWrites).isEqualTo(1)
  }

  @Test
  fun submitQuestion_whenLlmReady_runsScopedAskAndClearScopeCancelsAndRedispatches() = runTest(dispatcher) {
    val gate = CompletableDeferred<AskAnswer>()
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    askRepo.deferredAnswer = gate

    viewModel.applyLaunchRequest(
      SearchLaunchRequest(id = 2L, dossierId = "lease-1", dossierName = "Apartment Lease"),
    )
    advanceUntilIdle()
    assertThat(askRepo.availabilityCalls).isEqualTo(1)

    viewModel.onQueryChange("espresso")
    viewModel.onSubmitQuery()
    dispatcher.scheduler.runCurrent()

    assertThat(searchRepo.lastInstantDossierId).isEqualTo("lease-1")
    assertThat(searchRepo.lastSearchDossierId).isEqualTo("lease-1")
    assertThat(viewModel.uiState.value.askState.isLoading).isTrue()
    assertThat(askRepo.lastDossierId).isEqualTo("lease-1")

    gate.complete(
      AskAnswer(
        answer = "Renews on Nov 15 [1].",
        citations = listOf(Citation(1, pdfId, "espresso-manual.pdf", pageNumber = 4, excerpt = "Nov 15")),
        isGrounded = true,
      ),
    )
    advanceUntilIdle()

    assertThat(viewModel.uiState.value.askState.isLoading).isFalse()
    assertThat(viewModel.uiState.value.askState.answer?.answer).isEqualTo("Renews on Nov 15 [1].")

    viewModel.clearScope()
    advanceUntilIdle()
    assertThat(viewModel.uiState.value.scopedDossierId).isNull()
    assertThat(viewModel.uiState.value.askState.answer).isNull()
    assertThat(searchRepo.lastInstantDossierId).isNull()
    assertThat(searchRepo.lastSearchDossierId).isNull()
  }

  @Test
  fun resetSession_cancelsInFlightWorkClearsStateAndAllowsSameRequestId() = runTest(dispatcher) {
    val gate = CompletableDeferred<AskAnswer>()
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    askRepo.deferredAnswer = gate

    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 1L, initialQuery = "espresso"))
    advanceUntilIdle()
    viewModel.askOnDevice()
    dispatcher.scheduler.runCurrent()
    assertThat(viewModel.uiState.value.askState.isLoading).isTrue()

    viewModel.resetSession()
    advanceUntilIdle()

    val cleared = viewModel.uiState.value
    assertThat(cleared.isZeroQuery).isTrue()
    assertThat(cleared.contentHits).isEmpty()
    assertThat(cleared.instantHits).isEmpty()
    assertThat(cleared.askState.isLoading).isFalse()
    assertThat(cleared.askState.answer).isNull()

    // Reopening with the same request id works cleanly after resetSession().
    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 1L, initialQuery = "espresso"))
    advanceUntilIdle()
    assertThat(viewModel.uiState.value.contentHits).hasSize(2)
  }

  @Test
  fun typing_runsLayer1ImmediatelyBeforeDebouncedLayer2AndCancelsStaleSearch() = runTest(dispatcher) {
    val debouncedVm = SearchViewModel(
      searchRepository = searchRepo,
      documentCatalogRepository = catalogRepo,
      documentAskRepository = askRepo,
      fileStorage = FakeFileStorageRepository(),
      userPreferencesRepository = prefsRepo,
      appScope = appScope,
      ioDispatcher = dispatcher,
      debounceMillis = 150L,
      autoLoad = true,
    )

    debouncedVm.onQueryChange("espresso")
    dispatcher.scheduler.runCurrent()
    assertThat(debouncedVm.uiState.value.instantHits).hasSize(2)
    assertThat(debouncedVm.uiState.value.contentHits).isEmpty()
    assertThat(searchRepo.searchQueries).isEmpty()

    dispatcher.scheduler.advanceTimeBy(100L)
    debouncedVm.onQueryChange("other")
    dispatcher.scheduler.advanceTimeBy(150L)
    dispatcher.scheduler.runCurrent()

    assertThat(searchRepo.searchQueries).containsExactly("other")
  }

  @Test
  fun queryRevision_incrementsOnlyOnProgrammaticChanges() = runTest(dispatcher) {
    val initialRev = viewModel.uiState.value.queryRevision
    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 10L, initialQuery = "espresso"))
    advanceUntilIdle()
    val afterLaunch = viewModel.uiState.value.queryRevision
    assertThat(afterLaunch).isEqualTo(initialRev + 1L)

    viewModel.onQueryChange("espresso manual")
    assertThat(viewModel.uiState.value.queryRevision).isEqualTo(afterLaunch)

    viewModel.onSelectSuggestion("warranty")
    assertThat(viewModel.uiState.value.queryRevision).isEqualTo(afterLaunch + 1L)

    viewModel.clearQuery()
    assertThat(viewModel.uiState.value.queryRevision).isEqualTo(afterLaunch + 2L)
  }

  @Test
  fun submitQuestion_whenLlmUnavailable_skipsAskAndRunsSearchOnly() = runTest(dispatcher) {
    askRepo.availability = LlmAvailability.Unavailable("AICore missing")

    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 3L))
    advanceUntilIdle()
    viewModel.onQueryChange("espresso?")
    viewModel.onSubmitQuery()
    advanceUntilIdle()

    assertThat(askRepo.askCalls).isEqualTo(0)
    assertThat(viewModel.uiState.value.canAskOnDevice).isFalse()
    assertThat(viewModel.uiState.value.askState.answer).isNull()
  }

  @Test
  fun clearQuery_resetsResultsAndAskState() = runTest(dispatcher) {
    viewModel.onSelectSuggestion("espresso")
    advanceUntilIdle()
    assertThat(viewModel.uiState.value.contentHits).isNotEmpty()

    viewModel.clearQuery()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertThat(state.isZeroQuery).isTrue()
    assertThat(state.contentHits).isEmpty()
    assertThat(state.instantHits).isEmpty()
    assertThat(state.isSearching).isFalse()
  }

  @Test
  fun submitQuestionLessNaturalLanguage_triggersAskOnlyWhenContentHitsExist() = runTest(dispatcher) {
    val nlQuestion = "when does my lease expire"
    val hits = listOf(
      SearchHit(
        documentId = pdfId,
        displayName = "lease.pdf",
        pageNumber = 2,
        snippet = "Expires Dec 31, 2027.",
        score = 0.92f,
        documentType = DocumentType.PDF,
      ),
    )
    val customSearch = TestSearchRepository(
      discoveryInitial = SearchDiscoverySnapshot(),
      instantByQuery = emptyMap(),
      hitsByQuery = mapOf(nlQuestion to hits),
    )
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    val vm = SearchViewModel(
      searchRepository = customSearch,
      documentCatalogRepository = catalogRepo,
      documentAskRepository = askRepo,
      fileStorage = FakeFileStorageRepository(),
      userPreferencesRepository = prefsRepo,
      appScope = appScope,
      ioDispatcher = dispatcher,
      debounceMillis = 0L,
      autoLoad = true,
    )

    vm.applyLaunchRequest(SearchLaunchRequest(id = 11L))
    advanceUntilIdle()

    // Typing a question without submitting never calls Ask.
    vm.onQueryChange(nlQuestion)
    advanceUntilIdle()
    assertThat(askRepo.askCalls).isEqualTo(0)

    // Submitting a ?-less NL question with content hits auto-triggers Ask.
    vm.onSubmitQuery()
    advanceUntilIdle()
    assertThat(askRepo.askCalls).isEqualTo(1)
    assertThat(vm.uiState.value.askState.isLoading).isFalse()
    assertThat(vm.uiState.value.askState.answer).isNotNull()
  }

  @Test
  fun submitQuestion_withZeroContentHits_clearsLoadingAndSkipsAsk() = runTest(dispatcher) {
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 12L))
    advanceUntilIdle()

    viewModel.onQueryChange("when does my nonexistent boat expire")
    viewModel.onSubmitQuery()
    advanceUntilIdle()

    assertThat(viewModel.uiState.value.contentHits).isEmpty()
    assertThat(viewModel.uiState.value.askState.isLoading).isFalse()
    assertThat(viewModel.uiState.value.askState.answer).isNull()
    assertThat(askRepo.askCalls).isEqualTo(0)
  }

  @Test
  fun submitShortKeyword_whenUnscoped_runsSearchOnlyWithoutAutoAsk() = runTest(dispatcher) {
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 13L))
    advanceUntilIdle()

    viewModel.onQueryChange("espresso")
    viewModel.onSubmitQuery()
    advanceUntilIdle()

    assertThat(viewModel.uiState.value.contentHits).hasSize(2)
    assertThat(viewModel.uiState.value.canAskOnDevice).isTrue()
    assertThat(viewModel.uiState.value.askState.answer).isNull()
    assertThat(askRepo.askCalls).isEqualTo(0)
  }

  @Test
  fun submitQuery_whileAskIsLoading_doesNotRestartInFlightAsk() = runTest(dispatcher) {
    val gate = CompletableDeferred<AskAnswer>()
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    askRepo.deferredAnswer = gate

    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 14L, initialQuery = "espresso"))
    advanceUntilIdle()

    viewModel.askOnDevice()
    dispatcher.scheduler.runCurrent()
    assertThat(viewModel.uiState.value.askState.isLoading).isTrue()
    assertThat(askRepo.askCalls).isEqualTo(1)

    viewModel.onSubmitQuery()
    dispatcher.scheduler.runCurrent()
    assertThat(askRepo.askCalls).isEqualTo(1)
    assertThat(viewModel.uiState.value.askState.isLoading).isTrue()

    gate.complete(AskAnswer(answer = "Done [1].", citations = emptyList(), isGrounded = true))
    advanceUntilIdle()
    assertThat(viewModel.uiState.value.askState.isLoading).isFalse()
    assertThat(viewModel.uiState.value.askState.answer?.answer).isEqualTo("Done [1].")
  }

  @Test
  fun compareDocuments_loadsComparisonAndCancelsOnQueryChange() = runTest(dispatcher) {
    val prevId = DocumentId("Documents/lease_2025.pdf")
    val latestId = DocumentId("Documents/lease_2026.pdf")
    val gate = CompletableDeferred<DocumentComparison>()
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    askRepo.deferredComparison = gate

    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 15L, initialQuery = "lease"))
    advanceUntilIdle()

    viewModel.compareDocuments(prevId, latestId)
    dispatcher.scheduler.runCurrent()
    assertThat(viewModel.uiState.value.askState.comparisonState.isLoading).isTrue()
    assertThat(askRepo.compareCalls).isEqualTo(1)

    // Calling compareDocuments again while loading must not restart the in-flight request.
    viewModel.compareDocuments(prevId, latestId)
    dispatcher.scheduler.runCurrent()
    assertThat(askRepo.compareCalls).isEqualTo(1)
    assertThat(viewModel.uiState.value.askState.comparisonState.isLoading).isTrue()

    gate.complete(
      DocumentComparison(
        previousDocumentId = prevId,
        latestDocumentId = latestId,
        summary = "Rent increased by $150 per month.",
        keyChanges = listOf("Rent: $2,250 -> $2,400"),
        citations = listOf(Citation(1, prevId, "lease_2025.pdf", pageNumber = 1, excerpt = "$2,250")),
      ),
    )
    advanceUntilIdle()

    val loaded = viewModel.uiState.value.askState.comparisonState
    assertThat(loaded.isLoading).isFalse()
    assertThat(loaded.comparison?.summary).isEqualTo("Rent increased by $150 per month.")

    // Changing the query cancels in-flight comparison and clears comparison state.
    val secondGate = CompletableDeferred<DocumentComparison>()
    askRepo.deferredComparison = secondGate
    viewModel.compareDocuments(prevId, latestId)
    dispatcher.scheduler.runCurrent()
    assertThat(viewModel.uiState.value.askState.comparisonState.isLoading).isTrue()

    viewModel.onQueryChange("lease renewal")
    advanceUntilIdle()
    assertThat(viewModel.uiState.value.askState.comparisonState.isLoading).isFalse()
    assertThat(viewModel.uiState.value.askState.comparisonState.comparison).isNull()
  }

  @Test
  fun debounce_excludesExistingContentHitsFromInstantHitsAndDefersResultsQuery() = runTest(dispatcher) {
    val firstDocs = listOf(metadata(pdfId, "espresso-manual.pdf", DocumentType.PDF, 3_200L))
    val firstHits = listOf(
      SearchHit(
        documentId = pdfId,
        displayName = "espresso-manual.pdf",
        pageNumber = 4,
        snippet = "24-month limited warranty.",
        score = 0.9f,
        documentType = DocumentType.PDF,
      ),
    )
    val customSearch = TestSearchRepository(
      discoveryInitial = SearchDiscoverySnapshot(),
      instantByQuery = mapOf(
        "es" to firstDocs,
        "esp" to firstDocs + metadata(filenameOnlyId, "espresso-notes.txt", DocumentType.TEXT, 512L),
      ),
      hitsByQuery = mapOf(
        "es" to firstHits,
        "esp" to listOf(
          SearchHit(
            documentId = imgId,
            displayName = "espresso-receipt.jpg",
            pageNumber = 1,
            snippet = "Receipt.",
            score = 0.8f,
            documentType = DocumentType.IMAGE,
          ),
        ),
      ),
    )
    val vm = SearchViewModel(
      searchRepository = customSearch,
      documentCatalogRepository = catalogRepo,
      documentAskRepository = askRepo,
      fileStorage = FakeFileStorageRepository(),
      userPreferencesRepository = prefsRepo,
      appScope = appScope,
      ioDispatcher = dispatcher,
      debounceMillis = 150L,
      autoLoad = true,
    )

    vm.onQueryChange("es")
    advanceUntilIdle()
    assertThat(vm.uiState.value.contentHits.map { it.documentId }).containsExactly(pdfId)
    assertThat(vm.uiState.value.resultsQuery).isEqualTo("es")

    vm.onQueryChange("esp")
    dispatcher.scheduler.runCurrent()
    // During debounce window, stale content hit pdfId must not duplicate in instantHits and resultsQuery stays "es".
    assertThat(vm.uiState.value.instantHits.map { it.documentId }).containsExactly(filenameOnlyId)
    assertThat(vm.uiState.value.resultsQuery).isEqualTo("es")

    dispatcher.scheduler.advanceTimeBy(150L)
    advanceUntilIdle()
    assertThat(vm.uiState.value.contentHits.map { it.documentId }).containsExactly(imgId)
    assertThat(vm.uiState.value.resultsQuery).isEqualTo("esp")
  }

  @Test
  fun imageViewer_opensResultAndCitationImagesRejectsPdfAndClearsOnDismissOrClear() = runTest(dispatcher) {
    val citationImgId = DocumentId("DCIM/citation_photo.png")
    askRepo.availability = LlmAvailability.Ready("gemini-nano")
    askRepo.deferredAnswer = CompletableDeferred(
      AskAnswer(
        answer = "See photo [1].",
        citations = listOf(Citation(1, citationImgId, "citation_photo.png", pageNumber = 1, excerpt = "photo")),
        isGrounded = true,
      ),
    )
    viewModel.applyLaunchRequest(SearchLaunchRequest(id = 20L, initialQuery = "espresso"))
    advanceUntilIdle()

    assertThat(viewModel.tryOpenResultImage(pdfId)).isFalse()
    assertThat(viewModel.uiState.value.imageViewer).isNull()

    assertThat(viewModel.tryOpenResultImage(imgId)).isTrue()
    val viewer = checkNotNull(viewModel.uiState.value.imageViewer)
    assertThat(viewer.items.single().displayName).isEqualTo("espresso-receipt.jpg")
    assertThat(viewer.items.single().subtitle).contains("Screenshots")

    viewModel.dismissImageViewer()
    assertThat(viewModel.uiState.value.imageViewer).isNull()

    viewModel.askOnDevice()
    advanceUntilIdle()
    assertThat(viewModel.tryOpenResultImage(citationImgId)).isTrue()
    assertThat(viewModel.uiState.value.imageViewer?.items?.single()?.displayName).isEqualTo("citation_photo.png")

    viewModel.clearQuery()
    assertThat(viewModel.uiState.value.imageViewer).isNull()
  }

  private fun metadata(id: DocumentId, name: String, type: DocumentType, sizeBytes: Long) =
    DocumentMetadata(
      id = id,
      displayName = name,
      type = type,
      sizeBytes = sizeBytes,
      lastModifiedEpochMillis = 1_700_000_000_000L,
    )

  private class TestSearchRepository(
    discoveryInitial: SearchDiscoverySnapshot,
    private val instantByQuery: Map<String, List<DocumentMetadata>>,
    private val hitsByQuery: Map<String, List<SearchHit>>,
  ) : FakeSearchRepository(initialDiscovery = discoveryInitial) {
    val searchQueries = mutableListOf<String>()
    var lastInstantDossierId: String? = "unset"
    var lastSearchDossierId: String? = "unset"

    override suspend fun instantSearch(
      query: String,
      limit: Int,
      dossierId: String?,
    ): List<DocumentMetadata> {
      lastInstantDossierId = dossierId
      return instantByQuery[query].orEmpty().take(limit)
    }

    override suspend fun search(
      query: String,
      limit: Int,
      minScore: Float,
      dossierId: String?,
    ): List<SearchHit> {
      lastSearchDossierId = dossierId
      searchQueries.add(query)
      return hitsByQuery[query].orEmpty().take(limit)
    }
  }

  private class TestAskRepository : FakeDocumentAskRepository() {
    var deferredAnswer: CompletableDeferred<AskAnswer>? = null
    var deferredComparison: CompletableDeferred<DocumentComparison>? = null
    var lastDossierId: String? = null
    var compareCalls: Int = 0
    val availabilityCalls: Int get() = checkAvailabilityCalls

    override suspend fun ask(question: String, dossierId: String?, maxContextChunks: Int): AskAnswer {
      askCalls++
      lastDossierId = dossierId
      return deferredAnswer?.await()
        ?: AskAnswer(answer = "Stub answer", citations = emptyList(), isGrounded = false)
    }

    override suspend fun compareVersions(previousId: DocumentId, latestId: DocumentId): DocumentComparison {
      compareCalls++
      return deferredComparison?.await() ?: error("No deferredComparison configured")
    }
  }

  private class TestPreferencesRepository : FakeUserPreferencesRepository() {
    var firstSearchWrites: Int = 0

    override suspend fun setHasCompletedFirstSearch(completed: Boolean) {
      firstSearchWrites++
      super.setHasCompletedFirstSearch(completed)
    }
  }
}
