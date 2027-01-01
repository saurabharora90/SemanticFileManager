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
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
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
  private val queryTriggerFlow = MutableStateFlow<QueryTrigger?>(null)
  private var discoveryJob: Job? = null
  private var pipelineJob: Job? = null
  private var availabilityJob: Job? = null
  private var askJob: Job? = null
  private var compareJob: Job? = null
  private var lastAppliedRequestId: Long? = null
  private var lastCompletedQuery: Pair<String, String?>? = null

  private val _uiState = MutableStateFlow(SearchUiState())
  val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

  private val autoStartEnabled: Boolean = autoLoad

  private fun ensureDiscoveryObserving() {
    if (!autoStartEnabled || discoveryJob?.isActive == true) return
    discoveryJob = viewModelScope.launch {
      searchRepository.observeSearchDiscovery().collect { snapshot ->
        _uiState.update { it.copy(discovery = snapshot) }
      }
    }
  }

  private fun ensurePipelineObserving() {
    if (!autoStartEnabled || pipelineJob?.isActive == true) return
    pipelineJob = viewModelScope.launch {
      queryTriggerFlow.collectLatest { trigger ->
        if (trigger == null) return@collectLatest
        val trimmed = trigger.query.trim()
        val dossierId = trigger.dossierId
        if (trimmed.isEmpty()) {
          lastCompletedQuery = null
          _uiState.update {
            it.copy(
              resultsQuery = "",
              isSearching = false,
              contentHits = emptyList(),
              instantHits = emptyList(),
            )
          }
          return@collectLatest
        }

        val startMark = TimeSource.Monotonic.markNow()
        _uiState.update { it.copy(isSearching = true) }

        val instantDocs = searchRepository.instantSearch(trimmed, dossierId = dossierId)
        val instantModels = instantDocs.map(::toInstantItem)
        _uiState.update { state ->
          if (state.trimmedQuery == trimmed && state.scopedDossierId == dossierId) {
            val existingContentIds = state.contentHits.mapTo(HashSet(state.contentHits.size)) { it.documentId }
            state.copy(instantHits = instantModels.filter { it.documentId !in existingContentIds })
          } else {
            state
          }
        }

        if (!trigger.immediate && debounceMillis > 0L) {
          delay(debounceMillis)
        }

        val hits = searchRepository.search(trimmed, dossierId = dossierId)
        val metaIds = hits.map { it.documentId }.toSet()
        val metaById = if (metaIds.isEmpty()) {
          emptyMap()
        } else {
          documentCatalogRepository.getMetadataByIds(metaIds)
        }
        val contentModels = hits.map { hit -> toContentItem(hit, metaById[hit.documentId]) }
        val contentIds = hits.map { it.documentId }.toSet()
        val dedupedInstant = instantModels.filter { it.documentId !in contentIds }

        val matchesCurrent = _uiState.value.let {
          it.trimmedQuery == trimmed && it.scopedDossierId == dossierId
        }
        if (matchesCurrent) {
          lastCompletedQuery = trimmed to dossierId
        }
        _uiState.update { state ->
          if (state.trimmedQuery == trimmed && state.scopedDossierId == dossierId) {
            state.copy(
              resultsQuery = trimmed,
              isSearching = false,
              contentHits = contentModels,
              instantHits = dedupedInstant,
            )
          } else {
            state
          }
        }
        if (trigger.autoAskOnGroundedResults && matchesCurrent) {
          if (contentModels.isNotEmpty() && _uiState.value.llmAvailability is LlmAvailability.Ready) {
            askOnDevice()
          } else {
            _uiState.update { state ->
              if (
                state.trimmedQuery == trimmed &&
                state.scopedDossierId == dossierId &&
                state.askState.answer == null
              ) {
                state.copy(askState = SearchAskUiState())
              } else {
                state
              }
            }
          }
        }
        if (trigger.immediate || trimmed.length >= MIN_GRADUATION_QUERY_LENGTH) {
          markFirstSearchCompleted()
        }
        logcat(LOG_TAG, LogPriority.DEBUG) {
          "Search completed: queryLen=${trimmed.length}, scoped=${dossierId != null}, " +
            "immediate=${trigger.immediate}, contentHits=${contentModels.size}, " +
            "instantHits=${dedupedInstant.size}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
      }
    }
  }

  private fun refreshLlmAvailability() {
    if (!autoStartEnabled) return
    availabilityJob?.cancel()
    availabilityJob = viewModelScope.launch {
      val availability = documentAskRepository.checkAvailability()
      _uiState.update { it.copy(llmAvailability = availability) }
    }
  }

  fun applyLaunchRequest(request: SearchLaunchRequest) {
    if (lastAppliedRequestId == request.id) return
    lastAppliedRequestId = request.id
    lastCompletedQuery = null
    cancelAsk()
    ensureDiscoveryObserving()
    ensurePipelineObserving()
    val trimmedInitial = request.initialQuery.trim()
    _uiState.update { state ->
      state.copy(
        query = request.initialQuery,
        resultsQuery = "",
        queryRevision = state.queryRevision + 1L,
        scopedDossierId = request.dossierId,
        scopedDossierName = request.dossierName,
        contentHits = emptyList(),
        instantHits = emptyList(),
        isSearching = trimmedInitial.isNotEmpty(),
        askState = SearchAskUiState(),
        imageViewer = null,
      )
    }
    refreshLlmAvailability()
    dispatchQuery(
      query = request.initialQuery,
      dossierId = request.dossierId,
      immediate = trimmedInitial.isNotEmpty(),
    )
  }

  fun resetSession() {
    cancelAsk()
    discoveryJob?.cancel()
    discoveryJob = null
    pipelineJob?.cancel()
    pipelineJob = null
    availabilityJob?.cancel()
    availabilityJob = null
    lastAppliedRequestId = null
    lastCompletedQuery = null
    queryTriggerFlow.value = null
    _uiState.update { state ->
      SearchUiState(queryRevision = state.queryRevision + 1L)
    }
  }

  fun onQueryChange(newQuery: String) {
    val previousQuery = _uiState.value.query
    if (newQuery != previousQuery) {
      cancelAsk()
    }
    val dossierId = _uiState.value.scopedDossierId
    _uiState.update { state ->
      state.copy(
        query = newQuery,
        askState = if (newQuery != previousQuery) SearchAskUiState() else state.askState,
      )
    }
    dispatchQuery(query = newQuery, dossierId = dossierId, immediate = false)
  }

  fun onSelectSuggestion(query: String) {
    cancelAsk()
    val dossierId = _uiState.value.scopedDossierId
    _uiState.update { state ->
      state.copy(
        query = query,
        queryRevision = state.queryRevision + 1L,
        askState = SearchAskUiState(),
      )
    }
    dispatchQuery(query = query, dossierId = dossierId, immediate = true)
    markFirstSearchCompleted()
  }

  fun onSubmitQuery() {
    val state = _uiState.value
    val trimmed = state.trimmedQuery
    if (trimmed.isEmpty()) return
    if (state.askState.isLoading) return
    markFirstSearchCompleted()
    val shouldAutoAsk = state.llmAvailability is LlmAvailability.Ready &&
      AskIntentClassifier.isAskIntent(trimmed, isCollectionScoped = state.scopedDossierId != null)
    val searchAlreadyCurrent = lastCompletedQuery == (trimmed to state.scopedDossierId) && !state.isSearching
    if (shouldAutoAsk && searchAlreadyCurrent && state.contentHits.isNotEmpty()) {
      askOnDevice()
      return
    }
    if (shouldAutoAsk && !searchAlreadyCurrent) {
      // Reserve loading state immediately on Submit so hits below do not shift later.
      _uiState.update { it.copy(askState = SearchAskUiState(isLoading = true)) }
    }
    if (shouldAutoAsk && searchAlreadyCurrent && state.contentHits.isEmpty()) {
      return
    }
    dispatchQuery(
      query = state.query,
      dossierId = state.scopedDossierId,
      immediate = true,
      autoAskOnGroundedResults = shouldAutoAsk,
    )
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

  fun compareDocuments(previousId: DocumentId, latestId: DocumentId) {
    val state = _uiState.value
    if (state.llmAvailability !is LlmAvailability.Ready || state.askState.comparisonState.isLoading) {
      return
    }
    compareJob?.cancel()
    val expectedQuery = state.trimmedQuery
    val expectedDossierId = state.scopedDossierId
    _uiState.update { current ->
      current.copy(
        askState = current.askState.copy(
          comparisonState = SearchComparisonUiState(isLoading = true),
        ),
      )
    }
    compareJob = viewModelScope.launch {
      val startMark = TimeSource.Monotonic.markNow()
      val comparison = documentAskRepository.compareVersions(previousId, latestId)
      _uiState.update { current ->
        if (current.trimmedQuery == expectedQuery && current.scopedDossierId == expectedDossierId) {
          current.copy(
            askState = current.askState.copy(
              comparisonState = SearchComparisonUiState(isLoading = false, comparison = comparison),
            ),
          )
        } else {
          current
        }
      }
      logcat(LOG_TAG, LogPriority.INFO) {
        "Version comparison finished: keyChanges=${comparison.keyChanges.size}, " +
          "hasError=${comparison.errorReason != null}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
    }
  }

  fun clearQuery() {
    cancelAsk()
    lastCompletedQuery = null
    val dossierId = _uiState.value.scopedDossierId
    _uiState.update {
      it.copy(
        query = "",
        resultsQuery = "",
        queryRevision = it.queryRevision + 1L,
        isSearching = false,
        contentHits = emptyList(),
        instantHits = emptyList(),
        askState = SearchAskUiState(),
        imageViewer = null,
      )
    }
    dispatchQuery(query = "", dossierId = dossierId, immediate = true)
  }

  fun clearScope() {
    cancelAsk()
    lastCompletedQuery = null
    val currentQuery = _uiState.value.query
    val hasQuery = currentQuery.trim().isNotEmpty()
    _uiState.update {
      it.copy(
        scopedDossierId = null,
        scopedDossierName = null,
        resultsQuery = if (hasQuery) "" else it.resultsQuery,
        contentHits = if (hasQuery) emptyList() else it.contentHits,
        instantHits = if (hasQuery) emptyList() else it.instantHits,
        isSearching = hasQuery,
        askState = SearchAskUiState(),
        imageViewer = null,
      )
    }
    if (hasQuery) {
      dispatchQuery(query = currentQuery, dossierId = null, immediate = true)
    }
  }

  fun onResultOpened() {
    markFirstSearchCompleted()
  }

  fun resolveFile(documentId: DocumentId): File = fileStorage.resolveFile(documentId)

  fun tryOpenResultImage(documentId: DocumentId): Boolean {
    val state = _uiState.value
    val hitItem = state.contentHits.firstOrNull { it.documentId == documentId }
      ?: state.instantHits.firstOrNull { it.documentId == documentId }
    val viewerItem = if (hitItem != null) {
      if (!FileVisualKind.isInlineImage(hitItem.displayName, hitItem.documentType)) return false
      val subtitle = buildList {
        hitItem.sizeBytes?.takeIf { it > 0L }?.let { add(formatByteSize(it)) }
        if (hitItem.sourceLabel.isNotBlank()) add(hitItem.sourceLabel)
      }.joinToString(" · ")
      SfmImageViewerItem(
        key = hitItem.documentId.relativePath,
        file = hitItem.file ?: fileStorage.resolveFile(hitItem.documentId),
        displayName = hitItem.displayName,
        subtitle = subtitle,
        lastModifiedEpochMillis = hitItem.lastModifiedEpochMillis ?: 0L,
        sizeBytes = hitItem.sizeBytes ?: 0L,
        isSelected = null,
      )
    } else {
      val citation = state.askState.answer?.citations?.firstOrNull { it.documentId == documentId }
        ?: state.askState.comparisonState.comparison?.citations?.firstOrNull { it.documentId == documentId }
        ?: return false
      if (!FileVisualKind.isInlineImage(citation.displayName, DocumentType.OTHER)) {
        return false
      }
      SfmImageViewerItem(
        key = citation.documentId.relativePath,
        file = fileStorage.resolveFile(citation.documentId),
        displayName = citation.displayName,
        subtitle = deriveSourceLabel(citation.documentId.relativePath),
        lastModifiedEpochMillis = 0L,
        sizeBytes = 0L,
        isSelected = null,
      )
    }
    _uiState.update {
      it.copy(
        imageViewer = SearchImageViewerState(
          items = listOf(viewerItem),
          initialKey = viewerItem.key,
        ),
      )
    }
    return true
  }

  fun dismissImageViewer() {
    _uiState.update { it.copy(imageViewer = null) }
  }

  fun showMessage(text: String) {
    val event = SearchSnackbarEvent(id = snackbarIds.getAndIncrement(), text = text)
    _uiState.update { it.copy(snackbarEvent = event) }
  }

  fun consumeSnackbar(id: Long) {
    _uiState.update { state ->
      if (state.snackbarEvent?.id == id) state.copy(snackbarEvent = null) else state
    }
  }

  private fun dispatchQuery(
    query: String,
    dossierId: String?,
    immediate: Boolean,
    autoAskOnGroundedResults: Boolean = false,
  ) {
    ensurePipelineObserving()
    queryTriggerFlow.value = QueryTrigger(
      seq = triggerSeq.incrementAndGet(),
      query = query,
      dossierId = dossierId,
      immediate = immediate,
      autoAskOnGroundedResults = autoAskOnGroundedResults,
    )
  }

  private fun cancelAsk() {
    askJob?.cancel()
    askJob = null
    compareJob?.cancel()
    compareJob = null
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

  private data class QueryTrigger(
    val seq: Long,
    val query: String,
    val dossierId: String?,
    val immediate: Boolean,
    val autoAskOnGroundedResults: Boolean = false,
  )

  private companion object {
    const val LOG_TAG = "SearchViewModel"
    const val DEFAULT_DEBOUNCE_MILLIS = 150L
    const val MIN_GRADUATION_QUERY_LENGTH = 2
  }
}
