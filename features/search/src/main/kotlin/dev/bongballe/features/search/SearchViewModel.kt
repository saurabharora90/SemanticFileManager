package dev.bongballe.features.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentCatalogRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.deriveSourceLabel
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchHit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.logcat

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class SearchViewModel internal constructor(
  private val searchRepository: SearchRepository,
  private val documentCatalogRepository: DocumentCatalogRepository,
  private val documentAskRepository: DocumentAskRepository,
  private val fileStorage: FileStorageRepository,
  private val userPreferencesRepository: UserPreferencesRepository,
  private val appScope: CoroutineScope,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
  autoLoad: Boolean = true,
) : ViewModel() {

  @Inject
  constructor(
    searchRepository: SearchRepository,
    documentCatalogRepository: DocumentCatalogRepository,
    documentAskRepository: DocumentAskRepository,
    fileStorage: FileStorageRepository,
    userPreferencesRepository: UserPreferencesRepository,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    searchRepository = searchRepository,
    documentCatalogRepository = documentCatalogRepository,
    documentAskRepository = documentAskRepository,
    fileStorage = fileStorage,
    userPreferencesRepository = userPreferencesRepository,
    appScope = appScope,
    ioDispatcher = ioDispatcher,
    debounceMillis = DEFAULT_DEBOUNCE_MILLIS,
    autoLoad = true,
  )

  val ioContext: CoroutineContext
    get() = ioDispatcher

  private val snackbarIds = AtomicLong(1L)
  private val triggerSeq = AtomicLong(0L)
  private val markedFirstSearch = AtomicBoolean(false)
  private val queryTriggerFlow = MutableStateFlow(QueryTrigger(seq = 0L, query = "", immediate = false))
  private var askJob: Job? = null
  private var lastAppliedRequestId: Long? = null

  private val _uiState = MutableStateFlow(SearchUiState())
  val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

  init {
    if (autoLoad) {
      observeDiscovery()
      observeSearchPipeline()
      refreshLlmAvailability()
    }
  }

  private fun observeDiscovery() {
    viewModelScope.launch {
      searchRepository.observeSearchDiscovery().collect { snapshot ->
        _uiState.update { it.copy(discovery = snapshot) }
      }
    }
  }

  private fun observeSearchPipeline() {
    viewModelScope.launch {
      queryTriggerFlow.collectLatest { trigger ->
        val trimmed = trigger.query.trim()
        if (trimmed.isEmpty()) {
          _uiState.update {
            it.copy(
              isSearching = false,
              contentHits = emptyList(),
              instantHits = emptyList(),
            )
          }
          return@collectLatest
        }

        val startMark = TimeSource.Monotonic.markNow()
        _uiState.update { it.copy(isSearching = true) }

        val instantDocs = searchRepository.instantSearch(trimmed)
        val instantModels = instantDocs.map(::toInstantItem)
        _uiState.update { state ->
          if (state.trimmedQuery == trimmed) {
            state.copy(instantHits = instantModels)
          } else {
            state
          }
        }

        if (!trigger.immediate && debounceMillis > 0L) {
          delay(debounceMillis)
        }

        val hits = searchRepository.search(trimmed)
        val metaIds = hits.map { it.documentId }.toSet()
        val metaById = if (metaIds.isEmpty()) {
          emptyMap()
        } else {
          documentCatalogRepository.getMetadataByIds(metaIds)
        }
        val contentModels = hits.map { hit -> toContentItem(hit, metaById[hit.documentId]) }
        val contentIds = hits.map { it.documentId }.toSet()
        val dedupedInstant = instantModels.filter { it.documentId !in contentIds }

        _uiState.update { state ->
          if (state.trimmedQuery == trimmed) {
            state.copy(
              isSearching = false,
              contentHits = contentModels,
              instantHits = dedupedInstant,
            )
          } else {
            state
          }
        }
        if (trigger.immediate || trimmed.length >= MIN_GRADUATION_QUERY_LENGTH) {
          markFirstSearchCompleted()
        }
        logcat(LOG_TAG, LogPriority.DEBUG) {
          "Search completed: queryLen=${trimmed.length}, immediate=${trigger.immediate}, " +
            "contentHits=${contentModels.size}, instantHits=${dedupedInstant.size}, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
      }
    }
  }

  private fun refreshLlmAvailability() {
    viewModelScope.launch {
      val availability = documentAskRepository.checkAvailability()
      _uiState.update { it.copy(llmAvailability = availability) }
    }
  }

  fun applyLaunchRequest(request: SearchLaunchRequest) {
    if (lastAppliedRequestId == request.id) return
    lastAppliedRequestId = request.id
    cancelAsk()
    val trimmedInitial = request.initialQuery.trim()
    _uiState.update { state ->
      state.copy(
        query = request.initialQuery,
        scopedDossierId = request.dossierId,
        scopedDossierName = request.dossierName,
        contentHits = emptyList(),
        instantHits = emptyList(),
        isSearching = trimmedInitial.isNotEmpty(),
        askState = SearchAskUiState(),
      )
    }
    refreshLlmAvailability()
    dispatchQuery(request.initialQuery, immediate = trimmedInitial.isNotEmpty())
  }

  fun onQueryChange(newQuery: String) {
    val previousQuery = _uiState.value.query
    if (newQuery != previousQuery) {
      cancelAsk()
    }
    _uiState.update { state ->
      state.copy(
        query = newQuery,
        askState = if (newQuery != previousQuery) SearchAskUiState() else state.askState,
      )
    }
    dispatchQuery(newQuery, immediate = false)
  }

  fun onSelectSuggestion(query: String) {
    cancelAsk()
    _uiState.update { state ->
      state.copy(
        query = query,
        askState = SearchAskUiState(),
      )
    }
    dispatchQuery(query, immediate = true)
    markFirstSearchCompleted()
  }

  fun onSubmitQuery() {
    val state = _uiState.value
    val trimmed = state.trimmedQuery
    if (trimmed.isEmpty()) return
    dispatchQuery(state.query, immediate = true)
    markFirstSearchCompleted()
    val shouldAutoAsk = state.llmAvailability is LlmAvailability.Ready &&
      (trimmed.endsWith("?") || state.scopedDossierId != null)
    if (shouldAutoAsk && trimmed.length >= SearchUiState.MIN_ASK_QUERY_LENGTH) {
      askOnDevice()
    }
  }

  fun askOnDevice() {
    val state = _uiState.value
    val trimmed = state.trimmedQuery
    if (state.llmAvailability !is LlmAvailability.Ready || trimmed.length < SearchUiState.MIN_ASK_QUERY_LENGTH) {
      return
    }
    cancelAsk()
    markFirstSearchCompleted()
    val dossierId = state.scopedDossierId
    _uiState.update { it.copy(askState = SearchAskUiState(isLoading = true)) }
    askJob = viewModelScope.launch {
      val startMark = TimeSource.Monotonic.markNow()
      val answer = documentAskRepository.ask(
        question = trimmed,
        dossierId = dossierId,
      )
      _uiState.update { current ->
        if (current.trimmedQuery == trimmed && current.scopedDossierId == dossierId) {
          current.copy(askState = SearchAskUiState(isLoading = false, answer = answer))
        } else {
          current
        }
      }
      logcat(LOG_TAG, LogPriority.INFO) {
        "Ask finished: grounded=${answer.isGrounded}, citations=${answer.citations.size}, " +
          "cards=${answer.cards.size}, hasError=${answer.errorReason != null}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
    }
  }

  fun clearQuery() {
    cancelAsk()
    _uiState.update {
      it.copy(
        query = "",
        isSearching = false,
        contentHits = emptyList(),
        instantHits = emptyList(),
        askState = SearchAskUiState(),
      )
    }
    dispatchQuery("", immediate = true)
  }

  fun clearScope() {
    cancelAsk()
    _uiState.update {
      it.copy(
        scopedDossierId = null,
        scopedDossierName = null,
        askState = SearchAskUiState(),
      )
    }
  }

  fun onResultOpened() {
    markFirstSearchCompleted()
  }

  fun resolveFile(documentId: DocumentId): File = fileStorage.resolveFile(documentId)

  fun showMessage(text: String) {
    val event = SearchSnackbarEvent(id = snackbarIds.getAndIncrement(), text = text)
    _uiState.update { it.copy(snackbarEvent = event) }
  }

  fun consumeSnackbar(id: Long) {
    _uiState.update { state ->
      if (state.snackbarEvent?.id == id) state.copy(snackbarEvent = null) else state
    }
  }

  private fun dispatchQuery(query: String, immediate: Boolean) {
    queryTriggerFlow.value = QueryTrigger(
      seq = triggerSeq.incrementAndGet(),
      query = query,
      immediate = immediate,
    )
  }

  private fun cancelAsk() {
    askJob?.cancel()
    askJob = null
  }

  private fun markFirstSearchCompleted() {
    if (!markedFirstSearch.compareAndSet(false, true)) return
    appScope.launch {
      userPreferencesRepository.setHasCompletedFirstSearch(true)
    }
  }

  private fun toInstantItem(meta: DocumentMetadata): SearchResultItemUiModel = SearchResultItemUiModel(
    documentId = meta.id,
    displayName = meta.displayName,
    documentType = meta.type,
    sourceLabel = deriveSourceLabel(meta.id.relativePath),
    pageNumber = null,
    snippet = null,
    isContentMatch = false,
    sizeBytes = meta.sizeBytes,
    lastModifiedEpochMillis = meta.lastModifiedEpochMillis,
    file = fileStorage.resolveFile(meta.id),
  )

  private fun toContentItem(hit: SearchHit, meta: DocumentMetadata?): SearchResultItemUiModel =
    SearchResultItemUiModel(
      documentId = hit.documentId,
      displayName = hit.displayName,
      documentType = hit.documentType,
      sourceLabel = deriveSourceLabel(hit.documentId.relativePath),
      pageNumber = hit.pageNumber,
      snippet = hit.snippet,
      isContentMatch = true,
      sizeBytes = meta?.sizeBytes,
      lastModifiedEpochMillis = meta?.lastModifiedEpochMillis,
      file = fileStorage.resolveFile(hit.documentId),
    )

  private data class QueryTrigger(val seq: Long, val query: String, val immediate: Boolean)

  private companion object {
    const val LOG_TAG = "SearchViewModel"
    const val DEFAULT_DEBOUNCE_MILLIS = 150L
    const val MIN_GRADUATION_QUERY_LENGTH = 2
  }
}
