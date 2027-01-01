package dev.bongballe.features.now

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentCatalogRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.deriveSourceLabel
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatDueDateMonthDay
import dev.bongballe.libs.base.formatDuplicateLocationLabels
import dev.bongballe.libs.base.formatRelativeDuePhrase
import dev.bongballe.libs.base.isUpcomingDeadline
import dev.bongballe.libs.base.parseDeadlineDateOrNull
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.logcat

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class NowViewModel internal constructor(
  private val documentIndexer: DocumentIndexer,
  private val insightRepository: InsightRepository,
  private val dossierRepository: DossierRepository,
  private val documentCatalogRepository: DocumentCatalogRepository,
  private val searchRepository: SearchRepository,
  private val userPreferencesRepository: UserPreferencesRepository,
  private val fileStorage: FileStorageRepository,
  private val indexSyncTrigger: IndexSyncTrigger,
  private val appScope: CoroutineScope,
  private val clockMillis: () -> Long,
  autoLoad: Boolean,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
) : ViewModel() {

  @Inject
  constructor(
    documentIndexer: DocumentIndexer,
    insightRepository: InsightRepository,
    dossierRepository: DossierRepository,
    documentCatalogRepository: DocumentCatalogRepository,
    searchRepository: SearchRepository,
    userPreferencesRepository: UserPreferencesRepository,
    fileStorage: FileStorageRepository,
    indexSyncTrigger: IndexSyncTrigger,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    documentIndexer = documentIndexer,
    insightRepository = insightRepository,
    dossierRepository = dossierRepository,
    documentCatalogRepository = documentCatalogRepository,
    searchRepository = searchRepository,
    userPreferencesRepository = userPreferencesRepository,
    fileStorage = fileStorage,
    indexSyncTrigger = indexSyncTrigger,
    appScope = appScope,
    clockMillis = { System.currentTimeMillis() },
    autoLoad = true,
    ioDispatcher = ioDispatcher,
  )

  val ioContext: CoroutineContext
    get() = ioDispatcher

  private val snackbarIds = AtomicLong(1L)
  private val inFlightSeenIds = ConcurrentHashMap.newKeySet<InsightId>()
  private val focusInsightIdFlow = MutableStateFlow<String?>(null)
  private val currentDayFlow = MutableStateFlow(currentLocalDate())
  private val _uiState = MutableStateFlow(NowUiState())
  val uiState: StateFlow<NowUiState> = _uiState.asStateFlow()

  init {
    if (autoLoad) {
      observeFeed()
    }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  private fun observeFeed() {
    viewModelScope.launch {
      val projectedDbFeed = combine(
        insightRepository.observeInsights(includeDismissed = false),
        dossierRepository.observeDossiers(),
        focusInsightIdFlow,
        currentDayFlow,
      ) { insights, dossiers, focusId, _ ->
        DbFeedSnapshot(
          insights = insights,
          dossiers = dossiers,
          focusId = focusId,
        )
      }.mapLatest { snapshot ->
        projectDbFeed(snapshot, clockMillis())
      }

      combine(
        projectedDbFeed,
        documentIndexer.progress,
        searchRepository.observeSearchDiscovery(),
        userPreferencesRepository.preferences,
      ) { projected, progress, discovery, prefs ->
        val hasFeedContent = projected.deadlines.isNotEmpty() ||
          projected.storageSavings != null ||
          projected.dossiers.isNotEmpty()
        val isReadyProgress = progress !is IndexProgress.Scanning &&
          progress !is IndexProgress.Indexing &&
          progress !is IndexProgress.Failed
        val completed = progress as? IndexProgress.Completed
        val searchNudge = if (
          isReadyProgress &&
          discovery.totalSearchableCount > 0 &&
          !prefs.hasCompletedFirstSearch &&
          !prefs.searchNudgeDismissed
        ) {
          NowSearchNudgeUiModel(
            searchableDocumentCount = discovery.searchableDocumentCount,
            searchableImageCount = discovery.searchableImageCount,
            suggestions = discovery.suggestions,
            deferredCameraCount = completed?.deferredCameraCount ?: 0,
            pendingOcrModelCount = completed?.pendingOcrModelCount ?: 0,
            isCompact = hasFeedContent,
          )
        } else {
          null
        }
        NowUiState(
          loaded = true,
          indexProgress = progress,
          deadlines = projected.deadlines,
          storageSavings = projected.storageSavings,
          dossiers = projected.dossiers,
          searchNudge = searchNudge,
          emptyStateSuggestions = discovery.suggestions.take(MAX_EMPTY_SUGGESTIONS),
          focusInsightId = projected.focusInsightId,
          unseenInsightIds = projected.unseenInsightIds.filterNotTo(LinkedHashSet()) { it in inFlightSeenIds },
        )
      }.collect { state ->
        _uiState.update { current ->
          state.copy(
            snackbarEvent = current.snackbarEvent,
            imageViewer = current.imageViewer,
          )
        }
      }
    }
  }

  private suspend fun projectDbFeed(snapshot: DbFeedSnapshot, nowEpochMillis: Long): ProjectedDbFeed {
    val zoneId = zoneIdProvider()
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
    val activeDeadlines = snapshot.insights
      .filterIsInstance<Insight.Deadline>()
      .filter {
        it.status != InsightStatus.DONE &&
          it.status != InsightStatus.DISMISSED &&
          isUpcomingDeadline(it.dueDateIso, today)
      }
      .sortedWith(
        compareBy<Insight.Deadline> { parseDeadlineDateOrNull(it.dueDateIso) ?: LocalDate.MAX }
          .thenBy { it.createdAtEpochMillis },
      )

    val visibleDeadlines = selectVisibleDeadlines(activeDeadlines, snapshot.focusId)
    val deadlineDocIds = visibleDeadlines.mapNotNull { it.documentIds.firstOrNull() }.toSet()
    val metaById = if (deadlineDocIds.isEmpty()) {
      emptyMap()
    } else {
      documentCatalogRepository.getMetadataByIds(deadlineDocIds)
    }

    val deadlineModels = visibleDeadlines.mapNotNull { deadline ->
      val docId = deadline.documentIds.firstOrNull() ?: return@mapNotNull null
      val meta = metaById[docId]
      val monthDay = formatDueDateMonthDay(deadline.dueDateIso) ?: ("DUE" to "?")
      NowDeadlineCardUiModel(
        insightId = deadline.id,
        title = deadline.title,
        dueDateIso = deadline.dueDateIso,
        monthShort = monthDay.first,
        dayOfMonth = monthDay.second,
        relativeDuePhrase = formatRelativeDuePhrase(deadline.dueDateIso, nowEpochMillis, zoneId) ?: deadline.dueDateIso,
        documentId = docId,
        sourceFileName = meta?.displayName ?: docId.relativePath.substringAfterLast('/'),
        sourceType = meta?.type ?: DocumentType.OTHER,
        contextSnippet = deadline.contextSnippet,
        isHighlighted = snapshot.focusId != null && deadline.id.value == snapshot.focusId,
        sourceSizeBytes = meta?.sizeBytes ?: 0L,
        sourceLastModifiedEpochMillis = meta?.lastModifiedEpochMillis ?: 0L,
      )
    }

    val storageSavings = resolveStorageSavings(snapshot.insights)
    val unseenInsightIds = buildSet {
      for (deadline in visibleDeadlines) {
        if (deadline.status == InsightStatus.NEW && deadline.documentIds.isNotEmpty()) {
          add(deadline.id)
        }
      }
      if (storageSavings != null) {
        val savingsRow = snapshot.insights
          .filterIsInstance<Insight.StorageSavings>()
          .firstOrNull { it.id == storageSavings.insightId && it.status == InsightStatus.NEW }
        if (savingsRow != null) {
          add(savingsRow.id)
        }
      }
    }
    val activeAlertDocIds = buildSet {
      activeDeadlines.forEach { addAll(it.documentIds) }
      snapshot.insights
        .filterIsInstance<Insight.Duplicate>()
        .filter { it.status != InsightStatus.DONE && it.status != InsightStatus.DISMISSED }
        .forEach { addAll(it.documentIds) }
    }

    val dossierModels = snapshot.dossiers
      .sortedWith(
        compareByDescending<Dossier> { it.isPinned }
          .thenByDescending { it.documentIds.size }
          .thenBy { it.name.lowercase() },
      )
      .take(MAX_VISIBLE_DOSSIERS)
      .map { dossier ->
        NowDossierCardUiModel(
          id = dossier.id,
          name = dossier.name,
          fileCount = dossier.documentIds.size,
          isPinned = dossier.isPinned,
          hasActiveAlert = dossier.documentIds.any { it in activeAlertDocIds },
        )
      }

    return ProjectedDbFeed(
      deadlines = deadlineModels,
      storageSavings = storageSavings,
      dossiers = dossierModels,
      focusInsightId = snapshot.focusId,
      unseenInsightIds = unseenInsightIds,
    )
  }

  private fun selectVisibleDeadlines(
    sortedDeadlines: List<Insight.Deadline>,
    focusId: String?,
  ): List<Insight.Deadline> {
    val head = sortedDeadlines.take(MAX_VISIBLE_DEADLINES)
    if (focusId == null || head.any { it.id.value == focusId }) {
      return head
    }
    val focused = sortedDeadlines.firstOrNull { it.id.value == focusId } ?: return head
    return head + focused
  }

  private fun resolveStorageSavings(insights: List<Insight>): NowStorageSavingsUiModel? {
    val savingsInsight = insights
      .filterIsInstance<Insight.StorageSavings>()
      .firstOrNull { it.status != InsightStatus.DONE && it.status != InsightStatus.DISMISSED }
    val activeDuplicates = insights
      .filterIsInstance<Insight.Duplicate>()
      .filter { it.status != InsightStatus.DONE && it.status != InsightStatus.DISMISSED }
      .sortedWith(compareByDescending<Insight.Duplicate> { it.group.reclaimableBytes }.thenBy { it.id.value })
    val liveReclaimableBytes = activeDuplicates.sumOf { it.group.reclaimableBytes }
    val liveDuplicateGroupCount = activeDuplicates.size
    val staleFileCount = savingsInsight?.staleFileCount ?: 0
    if (liveReclaimableBytes <= 0L && staleFileCount <= 0) return null

    val topDuplicate = activeDuplicates.firstOrNull()
    val topDuplicateKeep = topDuplicate?.let { dup ->
      dup.group.members.firstOrNull { it.id == dup.group.suggestedKeepId } ?: dup.group.members.firstOrNull()
    }
    val topDuplicateLocations = if (topDuplicate != null && topDuplicateKeep != null) {
      val copies = topDuplicate.group.members
        .filter { it.id != topDuplicateKeep.id }
        .sortedWith(
          compareByDescending<DocumentMetadata> { it.lastModifiedEpochMillis }
            .thenBy { it.id.relativePath },
        )
      val locationLabels = formatDuplicateLocationLabels(topDuplicate.group.members.map { it.id.relativePath })
      val keepLoc = locationLabels[topDuplicateKeep.id.relativePath]
        ?: deriveSourceLabel(topDuplicateKeep.id.relativePath)
      val distinctCopyLoc = copies
        .map { locationLabels[it.id.relativePath] ?: deriveSourceLabel(it.id.relativePath) }
        .firstOrNull { it != keepLoc }
      val baseLoc = if (distinctCopyLoc != null) {
        "$distinctCopyLoc & $keepLoc"
      } else {
        "${topDuplicate.group.members.size} copies in $keepLoc"
      }
      if (activeDuplicates.size > 1) {
        "$baseLoc · +${activeDuplicates.size - 1} more"
      } else {
        baseLoc
      }
    } else {
      null
    }

    return NowStorageSavingsUiModel(
      insightId = savingsInsight?.id ?: InsightId(FALLBACK_SAVINGS_INSIGHT_ID),
      reclaimableBytes = liveReclaimableBytes,
      duplicateGroupCount = liveDuplicateGroupCount,
      staleFileCount = staleFileCount,
      topDuplicateFileName = topDuplicateKeep?.displayName,
      topDuplicateLocations = topDuplicateLocations,
      topDuplicateType = topDuplicateKeep?.type,
    )
  }

  fun setFocusInsightId(insightId: String?) {
    focusInsightIdFlow.value = insightId
  }

  fun markVisibleInsightsSeen() {
    val state = _uiState.value
    if (!state.loaded) return
    val ids = state.unseenInsightIds.filter { inFlightSeenIds.add(it) }
    if (ids.isEmpty()) return
    val idSet = ids.toSet()
    _uiState.update { it.copy(unseenInsightIds = it.unseenInsightIds - idSet) }
    appScope.launch {
      try {
        for (id in ids) {
          insightRepository.updateStatus(id, InsightStatus.SEEN)
        }
        logcat(LOG_TAG, LogPriority.DEBUG) { "Marked ${ids.size} visible insights as seen" }
      } finally {
        inFlightSeenIds.removeAll(idSet)
      }
    }
  }

  fun dismissDeadline(insightId: InsightId, onResolved: (Collection<InsightId>) -> Unit = {}) {
    viewModelScope.launch {
      appScope.async {
        insightRepository.updateStatus(insightId, InsightStatus.DISMISSED)
        onResolved(listOf(insightId))
        logcat(LOG_TAG, LogPriority.INFO) { "Dismissed deadline insight: id=${insightId.value}" }
      }.await()
      showMessage("Ignored reminder")
    }
  }

  fun markDeadlineAddedToCalendar(insightId: InsightId, onResolved: (Collection<InsightId>) -> Unit = {}) {
    appScope.launch {
      insightRepository.updateStatus(insightId, InsightStatus.DONE)
      onResolved(listOf(insightId))
      logcat(LOG_TAG, LogPriority.INFO) { "Marked deadline added to calendar: id=${insightId.value}" }
    }
  }

  fun scanPhotosNow() {
    logcat(LOG_TAG, LogPriority.INFO) { "User triggered full photo and document scan from Now" }
    indexSyncTrigger.requestFullSync()
  }

  fun dismissSearchNudge() {
    appScope.launch {
      userPreferencesRepository.setSearchNudgeDismissed(true)
      logcat(LOG_TAG, LogPriority.INFO) { "Dismissed ready-to-search nudge on Now" }
    }
  }

  fun resolveFile(documentId: DocumentId): File = fileStorage.resolveFile(documentId)

  fun tryOpenDeadlineImage(documentId: DocumentId): Boolean {
    val state = _uiState.value
    val deadline = state.deadlines.firstOrNull { it.documentId == documentId } ?: return false
    if (!FileVisualKind.isInlineImage(deadline.sourceFileName, deadline.sourceType)) return false
    val sourceLabel = deriveSourceLabel(documentId.relativePath)
    val subtitle = buildList {
      if (deadline.sourceSizeBytes > 0L) add(formatByteSize(deadline.sourceSizeBytes))
      if (sourceLabel.isNotBlank()) add(sourceLabel)
    }.joinToString(" · ")
    val item = SfmImageViewerItem(
      key = documentId.relativePath,
      file = fileStorage.resolveFile(documentId),
      displayName = deadline.sourceFileName,
      subtitle = subtitle,
      lastModifiedEpochMillis = deadline.sourceLastModifiedEpochMillis,
      sizeBytes = deadline.sourceSizeBytes,
      isSelected = null,
    )
    _uiState.update {
      it.copy(
        imageViewer = NowImageViewerState(
          items = listOf(item),
          initialKey = documentId.relativePath,
        ),
      )
    }
    return true
  }

  fun dismissImageViewer() {
    _uiState.update { it.copy(imageViewer = null) }
  }

  fun showMessage(text: String) {
    val event = NowSnackbarEvent(id = snackbarIds.getAndIncrement(), text = text)
    _uiState.update { it.copy(snackbarEvent = event) }
  }

  fun consumeSnackbar(id: Long) {
    _uiState.update { state ->
      if (state.snackbarEvent?.id == id) state.copy(snackbarEvent = null) else state
    }
  }

  fun refreshCurrentDate() {
    val today = currentLocalDate()
    if (currentDayFlow.value != today) {
      currentDayFlow.value = today
    }
  }

  private fun currentLocalDate(): LocalDate =
    Instant.ofEpochMilli(clockMillis()).atZone(zoneIdProvider()).toLocalDate()

  private data class DbFeedSnapshot(val insights: List<Insight>, val dossiers: List<Dossier>, val focusId: String?)

  private data class ProjectedDbFeed(
    val deadlines: List<NowDeadlineCardUiModel>,
    val storageSavings: NowStorageSavingsUiModel?,
    val dossiers: List<NowDossierCardUiModel>,
    val focusInsightId: String?,
    val unseenInsightIds: Set<InsightId>,
  )

  private companion object {
    const val LOG_TAG = "NowViewModel"
    const val MAX_VISIBLE_DEADLINES = 5
    const val MAX_VISIBLE_DOSSIERS = 6
    const val MAX_EMPTY_SUGGESTIONS = 3
    const val FALLBACK_SAVINGS_INSIGHT_ID = "savings:global"
  }
}
