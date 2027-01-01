package dev.bongballe.features.files

import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.files.DocumentTypeResolver
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.StorageChangeObserver
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.deriveSourceLabel
import dev.bongballe.libs.base.formatDueDateMonthDay
import dev.bongballe.libs.base.formatDuplicateGroupRationale
import dev.bongballe.libs.base.formatDuplicateGroupTitle
import dev.bongballe.libs.base.formatDuplicateLocationLabels
import dev.bongballe.libs.base.formatRelativeDuePhrase
import dev.bongballe.libs.base.isUpcomingDeadline
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.model.UserPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class FilesViewModel internal constructor(
  private val fileStorage: FileStorageRepository,
  private val storageRootProvider: StorageRootProvider,
  private val insightRepository: InsightRepository,
  private val dossierRepository: DossierRepository,
  private val ioDispatcher: CoroutineDispatcher,
  private val appScope: CoroutineScope,
  private val clockMillis: () -> Long,
  private val storageSummaryProvider: (File) -> StorageSummary?,
  private val indexSyncTrigger: IndexSyncTrigger = NoOpIndexSyncTrigger,
  private val documentIndexer: DocumentIndexer = IdleDocumentIndexer,
  private val defaultDispatcher: CoroutineDispatcher = ioDispatcher,
  private val storageChangeObserver: StorageChangeObserver = NoOpStorageChangeObserver,
  private val liveDirectoryRefreshDelayMillis: Long = DEFAULT_LIVE_DIRECTORY_REFRESH_DELAY_MILLIS,
  private val liveScanRefreshDelayMillis: Long = DEFAULT_LIVE_SCAN_REFRESH_DELAY_MILLIS,
  private val liveSubscriptionStopTimeoutMillis: Long = DEFAULT_LIVE_SUBSCRIPTION_STOP_TIMEOUT_MILLIS,
) : ViewModel() {

  @Inject
  constructor(
    fileStorage: FileStorageRepository,
    storageRootProvider: StorageRootProvider,
    insightRepository: InsightRepository,
    dossierRepository: DossierRepository,
    indexSyncTrigger: IndexSyncTrigger,
    documentIndexer: DocumentIndexer,
    storageChangeObserver: StorageChangeObserver,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithDispatcherType(DispatcherType.DEFAULT) defaultDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    fileStorage = fileStorage,
    storageRootProvider = storageRootProvider,
    insightRepository = insightRepository,
    dossierRepository = dossierRepository,
    ioDispatcher = ioDispatcher,
    appScope = appScope,
    clockMillis = { System.currentTimeMillis() },
    storageSummaryProvider = { root ->
      try {
        val stat = StatFs(root.absolutePath)
        val total = stat.totalBytes
        if (total > 0L) {
          StorageSummary(freeBytes = stat.availableBytes, totalBytes = total)
        } else {
          null
        }
      } catch (e: IllegalArgumentException) {
        logcat(LOG_TAG, LogPriority.WARN) { "Failed to read storage summary for ${root.name}: ${e.asLog()}" }
        null
      }
    },
    indexSyncTrigger = indexSyncTrigger,
    documentIndexer = documentIndexer,
    defaultDispatcher = defaultDispatcher,
    storageChangeObserver = storageChangeObserver,
  )

  internal val ioContext: CoroutineContext
    get() = ioDispatcher

  private val snackbarIds = AtomicLong(1L)
  private val mutationOpIds = AtomicLong(1L)
  private val scanRequestIds = AtomicLong(1L)
  private val watchGenerations = AtomicLong(0L)
  private val storageRoot: File
    get() = storageRootProvider.externalStorageRoot

  private val sources = MutableStateFlow(
    FilesSourceState(
      directory = RawDirectoryState(directory = storageRoot),
      nowEpochMillis = clockMillis(),
    ),
  )
  private val _uiState = MutableStateFlow(
    FilesUiState(
      sortOrder = sources.value.sortOrder,
      currentDirectory = storageRoot,
      nowEpochMillis = sources.value.nowEpochMillis,
    ),
  )
  val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()
  private val watchedDirectory = MutableStateFlow<DirectoryWatchTarget?>(null)
  private val directoryWatchActive = AtomicBoolean(false)
  private val watchedFolderPickerDirectory = MutableStateFlow<DirectoryWatchTarget?>(null)
  private val folderPickerWatchActive = AtomicBoolean(false)
  private val pendingScanRefreshOnLensExit = AtomicBoolean(false)
  private val inFlightTrashMutations = AtomicInteger(0)
  private val trashMutationEpoch = AtomicLong(0L)

  private var lastIndexProgress: IndexProgress = IndexProgress.Idle
  private var currentDirectoryJob: Job? = null
  private var scannedBucketsJob: Job? = null
  private var hydrationJob: Job? = null
  private var trashJob: Job? = null
  private var emptyTrashJob: Job? = null
  private var folderPickerJob: Job? = null

  init {
    // Subscribe the single projector before any source updates or repository collections start.
    startProjectionLoop()
    observeSemanticMetadata()
    observeLiveStorageChanges()
    loadCurrentDirectory()
    loadScannedBuckets(forceRefresh = false)
    loadTrash()
  }

  private fun startProjectionLoop() {
    viewModelScope.launch {
      var cache = FilesProjectionCache.EMPTY
      sources.collectLatest { sourceState ->
        val output = withContext(defaultDispatcher) {
          FilesStateProjector.project(
            sources = sourceState,
            cache = cache,
            fileResolver = fileStorage::resolveFile,
          )
        }
        cache = output.cache
        commitProjection(output.result)
      }
    }
  }

  private fun commitProjection(projection: FilesProjectionResult) {
    _uiState.update { state ->
      val hadActiveDossier = state.activeDossierId != null &&
        state.dossiers.any { it.id == state.activeDossierId }
      val activeDossier = state.activeDossierId?.let { id ->
        projection.dossiers.firstOrNull { it.id == id }
      }
      val nextActiveDossierId = if (hadActiveDossier && activeDossier == null) null else state.activeDossierId
      val nextActiveDossierFilter = normalizeDossierFilter(state.activeDossierFilter, activeDossier)
      val nextMergeDossiers = state.mergeDossiers?.let { merge ->
        if (projection.dossiers.size < 2) {
          null
        } else {
          val liveById = projection.dossiers.associateBy { it.id }
          val survivingSelected = merge.selectedIds.filter { it in liveById }
          val nextAnchor = merge.anchorDossierId?.takeIf { it in liveById }
          val nextName = if (!merge.hasEditedName) {
            survivingSelected.firstOrNull()?.let { liveById[it]?.name }.orEmpty()
          } else {
            merge.targetName
          }
          merge.copy(
            anchorDossierId = nextAnchor,
            selectedIds = survivingSelected,
            targetName = nextName,
          )
        }
      }
      val nextDeleteDossierTarget = state.deleteDossierTarget?.let { target ->
        projection.dossiers.firstOrNull { it.id == target.id }
      }
      val typeMatches = state.selectedType == projection.selectedType
      val nextTypeFiles = if (typeMatches) projection.typeFiles else state.typeFiles
      val nextIsLoadingTypeFiles = if (typeMatches) projection.isLoadingTypeFiles else state.isLoadingTypeFiles
      val nextActionSheetItem = state.actionSheetItem?.withFolderSize(
        projection.folderSizes,
        projection.hasLoadedFromDisk,
      )
      val nextDetailsTarget = state.detailsTarget?.withFolderSize(
        projection.folderSizes,
        projection.hasLoadedFromDisk,
      )
      val zoneId = ZoneId.systemDefault()
      val projectionToday = Instant.ofEpochMilli(projection.nowEpochMillis).atZone(zoneId).toLocalDate()
      val nextActiveInsightSheet = state.activeInsightSheet?.let { sheet ->
        val isStillActive = sources.value.semantic.insights.any {
          it.id == sheet.insightId && it.status != InsightStatus.DONE && it.status != InsightStatus.DISMISSED
        }
        when (sheet) {
          is ActiveFileInsightSheet.Deadline -> {
            if (!isStillActive || !isUpcomingDeadline(sheet.dueDateIso, projectionToday)) {
              null
            } else {
              val updatedRelative = formatRelativeDuePhrase(
                dueDateIso = sheet.dueDateIso,
                nowEpochMillis = projection.nowEpochMillis,
                zoneId = zoneId,
              ) ?: sheet.dueDateIso
              if (updatedRelative == sheet.relativeDuePhrase) {
                sheet
              } else {
                sheet.copy(relativeDuePhrase = updatedRelative)
              }
            }
          }
          is ActiveFileInsightSheet.Duplicate -> sheet.takeIf { isStillActive }
        }
      }
      val nextImageViewer = when (val viewer = state.imageViewer) {
        is FilesImageViewerState.DuplicateSheet ->
          if (nextActiveInsightSheet is ActiveFileInsightSheet.Duplicate &&
            nextActiveInsightSheet.insightId == viewer.insightId
          ) {
            viewer
          } else {
            null
          }
        else -> state.imageViewer
      }
      val candidate = state.copy(
        currentDirectory = projection.directory,
        isAtStorageRoot = projection.isAtStorageRoot,
        breadcrumbs = projection.breadcrumbs,
        storageSummary = projection.storageSummary,
        folders = projection.folders,
        files = projection.files,
        isLoading = !projection.isDirectoryLoaded,
        actionSheetItem = nextActionSheetItem,
        activeInsightSheet = nextActiveInsightSheet,
        imageViewer = nextImageViewer,
        detailsTarget = nextDetailsTarget,
        deleteDossierTarget = nextDeleteDossierTarget,
        typeSummaries = projection.typeSummaries,
        typeFiles = nextTypeFiles,
        isLoadingTypeFiles = nextIsLoadingTypeFiles,
        trashedItems = projection.trashedItems,
        totalTrashBytes = projection.totalTrashBytes,
        dossiers = projection.dossiers,
        activeDossierId = nextActiveDossierId,
        activeDossierFilter = nextActiveDossierFilter,
        mergeDossiers = nextMergeDossiers,
      )
      val nextSelectedPaths = pruneSelectedPaths(
        candidate = candidate,
        projection = projection,
        typeMatches = typeMatches,
      )
      val unchanged = candidate == state && nextSelectedPaths == state.selectedPaths
      if (unchanged) {
        state
      } else {
        candidate.copy(
          selectedPaths = nextSelectedPaths,
          nowEpochMillis = projection.nowEpochMillis,
        )
      }
    }
  }

  private fun pruneSelectedPaths(
    candidate: FilesUiState,
    projection: FilesProjectionResult,
    typeMatches: Boolean,
  ): Set<String> {
    if (candidate.selectedPaths.isEmpty()) return candidate.selectedPaths
    val canPrune = when {
      candidate.activeDossierId != null -> true
      candidate.activeLens == FilesLens.FOLDERS -> projection.isDirectoryLoaded
      candidate.activeLens == FilesLens.TYPES && candidate.selectedType != null ->
        typeMatches && !candidate.isLoadingTypeFiles && projection.hasLoadedFromDisk
      else -> true
    }
    if (!canPrune) return candidate.selectedPaths
    val surviving = candidate.visibleSelectableItems.mapTo(HashSet()) { it.relativePath }
    return candidate.selectedPaths.intersect(surviving)
  }

  private fun observeSemanticMetadata() {
    viewModelScope.launch {
      insightRepository.observeInsights()
        .catch { e ->
          logcat(LogPriority.WARN) { "Insights stream failed in FilesViewModel: ${e.asLog()}" }
        }
        .collect { insights ->
          val now = clockMillis()
          sources.update { src ->
            src.copy(
              semantic = src.semantic.copy(insights = insights),
              nowEpochMillis = now,
            )
          }
        }
    }
    viewModelScope.launch {
      dossierRepository.observeDossiers()
        .catch { e ->
          logcat(LogPriority.WARN) { "Dossiers stream failed in FilesViewModel: ${e.asLog()}" }
        }
        .collect { dossiers ->
          val activeDossierDocIds = dossiers.flatMapTo(HashSet()) { it.documentIds }
          val now = clockMillis()
          sources.update { src ->
            val retainedPurged = if (src.mutations.purgedDocIds.isEmpty()) {
              emptySet()
            } else {
              src.mutations.purgedDocIds.intersect(activeDossierDocIds)
            }
            val retainedPrefixes = if (src.mutations.purgedDirPrefixes.isEmpty()) {
              emptySet()
            } else {
              src.mutations.purgedDirPrefixes.filterTo(HashSet()) { prefix ->
                activeDossierDocIds.any { it.relativePath.startsWith(prefix) }
              }
            }
            src.copy(
              semantic = src.semantic.copy(dossiers = dossiers),
              mutations = src.mutations.copy(
                purgedDocIds = retainedPurged,
                purgedDirPrefixes = retainedPrefixes,
              ),
              nowEpochMillis = now,
            )
          }
        }
    }
    viewModelScope.launch {
      documentIndexer.progress.collect { progress ->
        val finishedPass = progress is IndexProgress.Completed && progress != lastIndexProgress
        lastIndexProgress = progress
        _uiState.update { it.copy(indexProgress = progress) }
        if (finishedPass) {
          loadCurrentDirectory()
          loadScannedBuckets(forceRefresh = !fileStorage.hasFreshScanSnapshot)
        }
      }
    }
  }

  private fun observeLiveStorageChanges() {
    viewModelScope.launch {
      var hasObservedSubscribers = false
      var activeObserverJob: Job? = null
      var stopGraceJob: Job? = null
      _uiState.subscriptionCount
        .map { it > 0 }
        .distinctUntilChanged()
        .collect { hasSubscribers ->
          if (hasSubscribers) {
            stopGraceJob?.cancel()
            stopGraceJob = null
            if (activeObserverJob == null) {
              if (hasObservedSubscribers) {
                refresh()
              }
              hasObservedSubscribers = true
              activeObserverJob = launch { collectLiveStorageChanges() }
            }
          } else if (activeObserverJob != null) {
            stopGraceJob?.cancel()
            stopGraceJob = if (liveSubscriptionStopTimeoutMillis > 0L) {
              launch {
                delay(liveSubscriptionStopTimeoutMillis)
                activeObserverJob?.cancel()
                activeObserverJob = null
                stopGraceJob = null
              }
            } else {
              activeObserverJob?.cancel()
              activeObserverJob = null
              null
            }
          }
        }
    }
  }

  private fun syncWatchedDirectory(rearmIfInactive: Boolean = false) {
    val desired = when {
      _uiState.value.activeLens == FilesLens.TRASH -> storageRootProvider.trashDirectory
      sources.value.directory.isLoaded -> sources.value.directory.directory
      else -> null
    }
    val current = watchedDirectory.value
    when {
      desired == null && current != null -> watchedDirectory.value = null
      desired != null && (
        current == null || current.directory != desired ||
          (rearmIfInactive && !directoryWatchActive.get())
        ) -> {
        watchedDirectory.value = DirectoryWatchTarget(
          directory = desired,
          generation = watchGenerations.incrementAndGet(),
        )
      }
    }
    syncWatchedFolderPickerDirectory()
  }

  private fun syncWatchedFolderPickerDirectory(rearmIfInactive: Boolean = false) {
    val mainDir = watchedDirectory.value?.directory
    val pickerDir = _uiState.value.folderPicker?.currentDirectory?.takeIf { it != mainDir }
    val current = watchedFolderPickerDirectory.value
    when {
      pickerDir == null && current != null -> watchedFolderPickerDirectory.value = null
      pickerDir != null && (
        current == null || current.directory != pickerDir ||
          (rearmIfInactive && !folderPickerWatchActive.get())
        ) -> {
        watchedFolderPickerDirectory.value = DirectoryWatchTarget(
          directory = pickerDir,
          generation = watchGenerations.incrementAndGet(),
        )
      }
    }
  }

  private suspend fun collectLiveStorageChanges() = coroutineScope {
    val fastRefreshSignals = Channel<Unit>(Channel.CONFLATED)
    val scanRefreshSignals = Channel<Unit>(Channel.CONFLATED)

    launch {
      watchedDirectory.collectLatest { target ->
        if (target == null) {
          directoryWatchActive.set(false)
          return@collectLatest
        }
        var sawEvent = false
        directoryWatchActive.set(true)
        try {
          storageChangeObserver.observeDirectoryChanges(target.directory).collect {
            sawEvent = true
            fastRefreshSignals.trySend(Unit)
            if (_uiState.value.activeLens != FilesLens.TRASH) {
              scanRefreshSignals.trySend(Unit)
            }
          }
        } finally {
          if (watchedDirectory.value == target) {
            directoryWatchActive.set(false)
          }
        }
        if (sawEvent) {
          fastRefreshSignals.trySend(Unit)
        }
      }
    }

    launch {
      watchedFolderPickerDirectory.collectLatest { target ->
        if (target == null) {
          folderPickerWatchActive.set(false)
          return@collectLatest
        }
        var sawEvent = false
        folderPickerWatchActive.set(true)
        try {
          storageChangeObserver.observeDirectoryChanges(target.directory).collect {
            sawEvent = true
            fastRefreshSignals.trySend(Unit)
            if (_uiState.value.activeLens != FilesLens.TRASH) {
              scanRefreshSignals.trySend(Unit)
            }
          }
        } finally {
          if (watchedFolderPickerDirectory.value == target) {
            folderPickerWatchActive.set(false)
          }
        }
        if (sawEvent) {
          fastRefreshSignals.trySend(Unit)
        }
      }
    }

    launch {
      storageChangeObserver.observeExternalStorageChanges().collect {
        if (_uiState.value.activeLens == FilesLens.TRASH) {
          pendingScanRefreshOnLensExit.set(true)
        } else {
          fastRefreshSignals.trySend(Unit)
          scanRefreshSignals.trySend(Unit)
        }
      }
    }

    launch {
      while (true) {
        fastRefreshSignals.receive()
        if (liveDirectoryRefreshDelayMillis > 0L) {
          delay(liveDirectoryRefreshDelayMillis)
        }
        fastRefreshSignals.tryReceive()
        reloadActiveSurfaceForLiveChange()
      }
    }

    launch {
      while (true) {
        scanRefreshSignals.receive()
        if (liveScanRefreshDelayMillis > 0L) {
          delay(liveScanRefreshDelayMillis)
        }
        scanRefreshSignals.tryReceive()
        loadScannedBuckets(forceRefresh = true)?.join()
      }
    }
  }

  private suspend fun reloadActiveSurfaceForLiveChange() {
    when (_uiState.value.activeLens) {
      FilesLens.FOLDERS -> loadCurrentDirectory().join()
      FilesLens.TRASH -> loadTrash().join()
      FilesLens.DOSSIERS,
      FilesLens.TYPES,
      -> Unit
    }
    val activePicker = _uiState.value.folderPicker
    if (activePicker != null) {
      refreshActiveFolderPicker(activePicker)
    }
  }

  private suspend fun refreshActiveFolderPicker(activePicker: FolderPickerState) {
    val refreshed = buildFolderPickerState(
      items = activePicker.sources,
      mode = activePicker.mode,
      directory = activePicker.currentDirectory,
    )
    _uiState.update { state ->
      val current = state.folderPicker
      if (current != null &&
        current.mode == activePicker.mode &&
        current.sources == activePicker.sources &&
        current.currentDirectory == activePicker.currentDirectory &&
        current != refreshed
      ) {
        state.copy(folderPicker = refreshed)
      } else {
        state
      }
    }
    syncWatchedFolderPickerDirectory(rearmIfInactive = true)
  }

  fun selectLens(lens: FilesLens) {
    logcat(LogPriority.DEBUG) { "Selected Files lens: $lens" }
    _uiState.update {
      it.copy(
        activeLens = lens,
        selectedPaths = emptySet(),
        activeDossierId = if (lens == FilesLens.DOSSIERS) it.activeDossierId else null,
      )
    }
    syncWatchedDirectory()
    if (lens == FilesLens.TRASH) {
      loadTrash()
      return
    }
    val needsForcedScan = pendingScanRefreshOnLensExit.getAndSet(false)
    when (lens) {
      FilesLens.FOLDERS -> {
        loadCurrentDirectory()
        if (needsForcedScan) {
          loadScannedBuckets(forceRefresh = true)
        }
      }
      FilesLens.DOSSIERS -> loadScannedBuckets(forceRefresh = needsForcedScan)
      FilesLens.TYPES -> loadScannedBuckets(forceRefresh = needsForcedScan)
      FilesLens.TRASH -> Unit
    }
  }

  fun toggleViewMode() {
    _uiState.update { state ->
      val next = if (state.viewMode == FilesViewMode.LIST) FilesViewMode.GRID else FilesViewMode.LIST
      logcat(LogPriority.DEBUG) { "Toggled Files view mode: ${state.viewMode} -> $next" }
      state.copy(viewMode = next)
    }
  }

  fun setSortOrder(order: FilesSortOrder) {
    logcat(LogPriority.DEBUG) { "Updated Files sort order: $order" }
    _uiState.update { it.copy(sortOrder = order) }
    sources.update { it.copy(sortOrder = order) }
  }

  fun navigateToDirectory(directory: File) {
    loadDirectory(targetDirectory = directory, updateNavigationState = true)
  }

  fun navigateToStorageRoot() {
    logcat(LogPriority.DEBUG) { "Navigating to storage root" }
    loadDirectory(targetDirectory = storageRoot, updateNavigationState = true, clearSelectedType = true)
  }

  fun navigateUp(): Boolean {
    val state = _uiState.value
    return when {
      state.isSelectionMode -> {
        clearSelection()
        true
      }
      state.activeDossierId != null -> {
        closeDossier()
        true
      }
      state.activeLens == FilesLens.TYPES && state.selectedType != null -> {
        selectType(null)
        true
      }
      state.activeLens == FilesLens.FOLDERS && !state.isAtStorageRoot -> {
        val parent = state.currentDirectory?.parentFile ?: return false
        navigateToDirectory(parent)
        true
      }
      else -> false
    }
  }

  fun selectType(bucket: FileTypeCategory?) {
    logcat(LogPriority.DEBUG) { "Selected Files type bucket: $bucket" }
    if (bucket == null) {
      val wasSelected = sources.value.selectedType != null || _uiState.value.selectedType != null
      _uiState.update {
        it.copy(selectedType = null, typeFiles = emptyList(), isLoadingTypeFiles = false, selectedPaths = emptySet())
      }
      if (wasSelected) {
        sources.update { it.copy(selectedType = null, typeSelectionSeq = it.typeSelectionSeq + 1L) }
      }
      return
    }
    if (bucket == sources.value.selectedType) {
      _uiState.update { it.copy(selectedPaths = emptySet()) }
      return
    }
    val now = clockMillis()
    _uiState.update {
      it.copy(selectedType = bucket, typeFiles = emptyList(), isLoadingTypeFiles = true, selectedPaths = emptySet())
    }
    sources.update {
      it.copy(
        selectedType = bucket,
        typeSelectionSeq = it.typeSelectionSeq + 1L,
        nowEpochMillis = now,
      )
    }
  }

  fun startSelection(item: FileEntryItem) {
    logcat(LogPriority.DEBUG) { "Started multi-select mode: initial=${item.relativePath}" }
    _uiState.update { it.copy(selectedPaths = setOf(item.relativePath)) }
  }

  fun toggleSelection(item: FileEntryItem) {
    _uiState.update { state ->
      val updated = if (item.relativePath in state.selectedPaths) {
        state.selectedPaths - item.relativePath
      } else {
        state.selectedPaths + item.relativePath
      }
      state.copy(selectedPaths = updated)
    }
  }

  fun selectAllVisible() {
    _uiState.update { state ->
      val visible = state.visibleSelectableItems.map { it.relativePath }.toSet()
      val next = if (visible.isNotEmpty() && state.selectedPaths.containsAll(visible)) emptySet() else visible
      state.copy(selectedPaths = next)
    }
  }

  fun clearSelection() {
    if (_uiState.value.selectedPaths.isNotEmpty()) {
      logcat(LogPriority.DEBUG) { "Cleared selection (${_uiState.value.selectedPaths.size} items)" }
    }
    _uiState.update { it.copy(selectedPaths = emptySet()) }
  }

  fun openDossier(dossierId: String) {
    logcat(LogPriority.DEBUG) { "Opened dossier detail: id=$dossierId" }
    _uiState.update {
      it.copy(
        activeDossierId = dossierId,
        activeDossierFilter = DossierFilter.All,
        selectedPaths = emptySet(),
      )
    }
  }

  fun closeDossier() {
    logcat(LogPriority.DEBUG) { "Closed dossier detail" }
    _uiState.update {
      it.copy(activeDossierId = null, activeDossierFilter = DossierFilter.All, selectedPaths = emptySet())
    }
  }

  fun openDossierFromExternal(dossierId: String) {
    logcat(LogPriority.DEBUG) { "Opened dossier from external navigation: id=$dossierId" }
    _uiState.update {
      it.copy(
        activeLens = FilesLens.DOSSIERS,
        activeDossierId = dossierId,
        activeDossierFilter = DossierFilter.All,
        selectedPaths = emptySet(),
      )
    }
    syncWatchedDirectory()
    val needsForcedScan = pendingScanRefreshOnLensExit.getAndSet(false)
    loadScannedBuckets(forceRefresh = needsForcedScan)
  }

  fun openDossiersLens() {
    logcat(LogPriority.DEBUG) { "Opened dossiers lens from external navigation" }
    _uiState.update {
      it.copy(
        activeLens = FilesLens.DOSSIERS,
        activeDossierId = null,
        activeDossierFilter = DossierFilter.All,
        selectedPaths = emptySet(),
      )
    }
    syncWatchedDirectory()
    val needsForcedScan = pendingScanRefreshOnLensExit.getAndSet(false)
    loadScannedBuckets(forceRefresh = needsForcedScan)
  }

  fun selectDossierFilter(filter: DossierFilter) {
    logcat(LogPriority.DEBUG) { "Selected dossier filter: $filter" }
    _uiState.update { it.copy(activeDossierFilter = filter, selectedPaths = emptySet()) }
  }

  fun togglePinDossier(dossierId: String) {
    val current = _uiState.value.dossiers.firstOrNull { it.id == dossierId } ?: return
    val targetPinned = !current.isPinned
    viewModelScope.launch {
      appScope.async {
        dossierRepository.setPinned(dossierId, targetPinned)
        logcat(LogPriority.INFO) { "Dossier pin committed: id=$dossierId, pinned=$targetPinned" }
      }.await()
    }
  }

  fun openRenameDossierDialog(dossier: DossierCardUiModel) {
    _uiState.update { it.copy(renameDossierTarget = dossier) }
  }

  fun dismissRenameDossierDialog() {
    _uiState.update { it.copy(renameDossierTarget = null) }
  }

  fun openDeleteDossierDialog(dossier: DossierCardUiModel) {
    _uiState.update { it.copy(deleteDossierTarget = dossier) }
  }

  fun dismissDeleteDossierDialog() {
    _uiState.update { it.copy(deleteDossierTarget = null) }
  }

  fun confirmDeleteDossier(dossierId: String) {
    val state = _uiState.value
    val target = state.deleteDossierTarget?.takeIf { it.id == dossierId }
      ?: state.dossiers.firstOrNull { it.id == dossierId }
    _uiState.update { it.copy(deleteDossierTarget = null) }
    if (target == null) return
    val eligible = target.files.filter { it.documentId != null }
    if (eligible.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Ignored collection trash with zero eligible files: id=$dossierId" }
      showMessage("Only items inside storage can be moved to Trash")
      return
    }
    trashItemsInternal(eligible, clearSelection = true)
  }

  fun confirmRenameDossier(dossierId: String, newName: String) {
    val trimmed = newName.trim()
    _uiState.update { it.copy(renameDossierTarget = null) }
    if (trimmed.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Rejected blank dossier rename for id=$dossierId" }
      showMessage("Collection name cannot be empty")
      return
    }
    viewModelScope.launch {
      appScope.async {
        dossierRepository.renameDossier(dossierId, trimmed)
        logcat(LogPriority.INFO) { "Dossier rename committed: id=$dossierId" }
      }.await()
      showMessage("Renamed to $trimmed")
    }
  }

  fun openMergeDossiersSheet(initialDossierId: String? = null) {
    val state = _uiState.value
    if (state.dossiers.size < 2) return
    val anchor = initialDossierId?.let { id -> state.dossiers.firstOrNull { it.id == id } }
    _uiState.update {
      it.copy(
        mergeDossiers = MergeDossiersState(
          anchorDossierId = anchor?.id,
          selectedIds = anchor?.let { listOf(it.id) }.orEmpty(),
          targetName = anchor?.name.orEmpty(),
          hasEditedName = false,
        ),
      )
    }
  }

  fun toggleMergeDossierSelection(dossierId: String) {
    _uiState.update { state ->
      val merge = state.mergeDossiers ?: return@update state
      val liveById = state.dossiers.associateBy { it.id }
      if (dossierId !in liveById) return@update state
      val nextSelected = if (dossierId in merge.selectedIds) {
        merge.selectedIds - dossierId
      } else {
        merge.selectedIds + dossierId
      }
      val nextName = if (!merge.hasEditedName) {
        nextSelected.firstOrNull()?.let { liveById[it]?.name }.orEmpty()
      } else {
        merge.targetName
      }
      state.copy(
        mergeDossiers = merge.copy(
          selectedIds = nextSelected,
          targetName = nextName,
        ),
      )
    }
  }

  fun updateMergeDossiersName(name: String) {
    _uiState.update { state ->
      val merge = state.mergeDossiers ?: return@update state
      state.copy(mergeDossiers = merge.copy(targetName = name, hasEditedName = true))
    }
  }

  fun dismissMergeDossiersSheet() {
    _uiState.update { it.copy(mergeDossiers = null) }
  }

  fun confirmMergeDossiers() {
    val state = _uiState.value
    val merge = state.mergeDossiers ?: return
    val dossiersById = state.dossiers.associateBy { it.id }
    val validIds = merge.selectedIds.distinct().filter { it in dossiersById }
    val trimmedName = merge.targetName.trim()
    if (validIds.size < 2) {
      logcat(LogPriority.DEBUG) { "Rejected dossier merge: selected=${validIds.size}" }
      _uiState.update { it.copy(mergeDossiers = null) }
      showMessage("Select at least 2 collections to merge")
      return
    }
    if (trimmedName.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Rejected blank dossier merge name" }
      _uiState.update { it.copy(mergeDossiers = null) }
      showMessage("Collection name cannot be empty")
      return
    }
    val activeId = state.activeDossierId
    val mergingActiveDossier = activeId != null && activeId in validIds
    val orderedSourceIds = if (mergingActiveDossier) {
      listOf(activeId) + validIds.filterNot { it == activeId }
    } else {
      validIds
    }
    _uiState.update { it.copy(mergeDossiers = null) }
    viewModelScope.launch {
      val merged = appScope.async {
        try {
          val result = dossierRepository.mergeDossiers(orderedSourceIds, trimmedName)
          logcat(LogPriority.INFO) {
            "Dossier merge committed: sources=$orderedSourceIds, targetId=${result.id}"
          }
          result
        } catch (e: CancellationException) {
          throw e
        } catch (e: IllegalArgumentException) {
          logcat(LogPriority.WARN) { "Dossier merge rejected for sources=$orderedSourceIds: ${e.asLog()}" }
          null
        }
      }.await()
      if (merged == null) {
        showMessage("Could not merge selected collections")
        return@launch
      }
      if (mergingActiveDossier) {
        _uiState.update { current ->
          if (current.activeDossierId == activeId || current.activeDossierId == merged.id) {
            current.copy(
              activeDossierId = merged.id,
              activeDossierFilter = DossierFilter.All,
              selectedPaths = emptySet(),
            )
          } else {
            current
          }
        }
      }
      showMessage("Merged ${orderedSourceIds.size} collections into $trimmedName")
    }
  }

  fun openAddToDossierSheet(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = null, addToDossierTarget = item) }
  }

  fun dismissAddToDossierSheet() {
    _uiState.update { it.copy(addToDossierTarget = null) }
  }

  fun addDocumentToExistingDossier(dossierId: String, item: FileEntryItem) {
    val docId = item.documentId
    _uiState.update { it.copy(addToDossierTarget = null) }
    if (item.isDirectory || docId == null) {
      logcat(LogPriority.WARN) { "Rejected add-to-dossier for non-storage item: name=${item.name}" }
      showMessage("Only files on your device can be added to collections")
      return
    }
    val dossierName = _uiState.value.dossiers.firstOrNull { it.id == dossierId }?.name ?: "collection"
    viewModelScope.launch {
      appScope.async {
        dossierRepository.addDocumentToDossier(dossierId, docId)
        logcat(LogPriority.INFO) { "Dossier add committed: id=$dossierId, path=${docId.relativePath}" }
      }.await()
      showMessage("Added to $dossierName")
    }
  }

  fun createDossierWithDocument(name: String, item: FileEntryItem) {
    val trimmed = name.trim()
    val docId = item.documentId
    _uiState.update { it.copy(addToDossierTarget = null) }
    if (trimmed.isEmpty() || item.isDirectory || docId == null) {
      logcat(LogPriority.DEBUG) {
        "Rejected dossier creation: blankName=${trimmed.isEmpty()}, isDir=${item.isDirectory}, " +
          "hasDocId=${docId != null}"
      }
      showMessage("Enter a collection name")
      return
    }
    viewModelScope.launch {
      appScope.async {
        val created = dossierRepository.createDossier(trimmed, listOf(docId))
        logcat(LogPriority.INFO) { "Dossier create committed: id=${created.id}, path=${docId.relativePath}" }
        created
      }.await()
      showMessage("Created collection $trimmed")
    }
  }

  fun removeDocumentFromActiveDossier(item: FileEntryItem) {
    val activeDossier = _uiState.value.activeDossier ?: return
    if (item.isDirectory) return
    val docId = item.documentId ?: return
    _uiState.update { it.copy(actionSheetItem = null) }
    viewModelScope.launch {
      appScope.async {
        dossierRepository.removeDocumentFromDossier(activeDossier.id, docId)
        logcat(LogPriority.INFO) {
          "Dossier remove committed: id=${activeDossier.id}, path=${docId.relativePath}"
        }
      }.await()
      if (activeDossier.fileCount <= 1) {
        closeDossier()
      }
      showMessage("Removed from ${activeDossier.name}")
    }
  }

  fun refresh() {
    loadCurrentDirectory()
    loadScannedBuckets(forceRefresh = true)
    loadTrash()
    val activePicker = _uiState.value.folderPicker
    if (activePicker != null) {
      folderPickerJob?.cancel()
      folderPickerJob = viewModelScope.launch {
        refreshActiveFolderPicker(activePicker)
      }
    }
  }

  fun refreshCurrentDate() {
    val now = clockMillis()
    val zoneId = ZoneId.systemDefault()
    val newDay = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
    sources.update { src ->
      val currentDay = Instant.ofEpochMilli(src.nowEpochMillis).atZone(zoneId).toLocalDate()
      if (currentDay == newDay) src else src.copy(nowEpochMillis = now)
    }
  }

  fun openActionSheet(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = item, selectedPaths = emptySet()) }
  }

  fun dismissActionSheet() {
    _uiState.update { it.copy(actionSheetItem = null) }
  }

  fun resolveFile(documentId: DocumentId): File = fileStorage.resolveFile(documentId)

  fun openInsightSheet(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = null) }
    val badge = item.badge ?: return
    val insight = sources.value.semantic.insights.firstOrNull {
      it.id == badge.insightId && it.status != InsightStatus.DISMISSED && it.status != InsightStatus.DONE
    }
    if (insight == null) {
      showMessage("Insight is no longer active")
      return
    }
    val sheet = when (insight) {
      is Insight.Deadline -> {
        val now = clockMillis()
        val zoneId = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
        if (!isUpcomingDeadline(insight.dueDateIso, today)) {
          refreshCurrentDate()
          showMessage("Insight is no longer active")
          return
        }
        val monthDay = formatDueDateMonthDay(insight.dueDateIso) ?: ("DUE" to "?")
        ActiveFileInsightSheet.Deadline(
          insightId = insight.id,
          title = insight.title,
          dueDateIso = insight.dueDateIso,
          monthShort = monthDay.first,
          dayOfMonth = monthDay.second,
          relativeDuePhrase = formatRelativeDuePhrase(insight.dueDateIso, now, zoneId) ?: insight.dueDateIso,
          documentId = item.documentId ?: insight.documentIds.first(),
          sourceFileName = item.name,
          sourceType = item.documentType,
          contextSnippet = insight.contextSnippet,
          sourceSizeBytes = item.sizeBytes ?: 0L,
          sourceLastModifiedEpochMillis = item.lastModifiedEpochMillis,
        )
      }
      is Insight.Duplicate -> {
        val isHidden = sources.value.mutations.hiddenDocumentFilter()
        val remainingMembers = insight.group.members.filterNot { isHidden(it.id) }
        if (remainingMembers.size < 2) {
          showMessage("Duplicate already resolved")
          return
        }
        val sortedMembers = remainingMembers.sortedWith(
          compareByDescending<DocumentMetadata> { it.id == insight.group.suggestedKeepId }
            .thenByDescending { it.lastModifiedEpochMillis }
            .thenBy { it.displayName.lowercase() },
        )
        val effectiveKeepId = sortedMembers.firstOrNull { it.id == insight.group.suggestedKeepId }?.id
          ?: sortedMembers.first().id
        val locationLabels = formatDuplicateLocationLabels(sortedMembers.map { it.id.relativePath })
        val members = sortedMembers.map { meta ->
          DuplicateSheetMember(
            documentId = meta.id,
            displayName = meta.displayName,
            type = meta.type,
            sizeBytes = meta.sizeBytes,
            sourceLabel = locationLabels[meta.id.relativePath] ?: deriveSourceLabel(meta.id.relativePath),
            isSelectedForTrash = meta.id != effectiveKeepId,
            isSuggestedKeep = meta.id == effectiveKeepId,
            file = fileStorage.resolveFile(meta.id),
            lastModifiedEpochMillis = meta.lastModifiedEpochMillis,
          )
        }
        ActiveFileInsightSheet.Duplicate(
          insightId = insight.id,
          kind = insight.group.kind,
          title = formatDuplicateGroupTitle(insight.group.kind, members.size),
          rationale = formatDuplicateGroupRationale(insight.group.kind, members.map { it.documentId.relativePath }),
          members = members,
        )
      }
      else -> {
        showMessage("Insight is no longer active")
        return
      }
    }
    _uiState.update { it.copy(activeInsightSheet = sheet) }
  }

  fun dismissInsightSheet() {
    _uiState.update { it.withoutInsightSheet() }
  }

  fun tryOpenImageViewerForFile(file: FileEntryItem): Boolean {
    if (file.isDirectory || !FileVisualKind.isInlineImage(file.name, file.documentType)) return false
    val state = _uiState.value
    val activeDossier = state.activeDossier
    val (sourceList, showParentLabel) = when {
      activeDossier != null -> {
        val available = availableDossierFilters(activeDossier.files)
        val effectiveFilter = if (state.activeDossierFilter in available) {
          state.activeDossierFilter
        } else {
          DossierFilter.All
        }
        filterDossierFiles(activeDossier.files, effectiveFilter) to true
      }
      state.activeLens == FilesLens.FOLDERS -> state.files to false
      state.activeLens == FilesLens.TYPES && state.selectedType != null -> state.typeFiles to true
      else -> listOf(file) to false
    }
    val imageEntries = sourceList
      .filter { !it.isDirectory && FileVisualKind.isInlineImage(it.name, it.documentType) }
      .ifEmpty { listOf(file) }
    val effectiveEntries = if (imageEntries.any { it.relativePath == file.relativePath }) {
      imageEntries
    } else {
      listOf(file)
    }
    val viewerItems = effectiveEntries.map { item ->
      SfmImageViewerItem(
        key = item.relativePath,
        file = item.file,
        displayName = item.name,
        subtitle = if (showParentLabel) item.parentLabel else "",
        lastModifiedEpochMillis = item.lastModifiedEpochMillis,
        sizeBytes = item.sizeBytes ?: 0L,
        isSelectedForTrash = null,
      )
    }
    _uiState.update {
      it.copy(
        imageViewer = FilesImageViewerState.Collection(
          items = viewerItems,
          initialKey = file.relativePath,
          formatSubtitlesLazily = true,
        ),
      )
    }
    return true
  }

  fun tryOpenImageViewerForActiveInsight(documentId: DocumentId): Boolean {
    val state = _uiState.value
    return when (val sheet = state.activeInsightSheet) {
      is ActiveFileInsightSheet.Duplicate -> {
        val member = sheet.members.firstOrNull { it.documentId == documentId } ?: return false
        if (!FileVisualKind.isInlineImage(member.displayName, member.type)) return false
        _uiState.update {
          it.copy(
            imageViewer = FilesImageViewerState.DuplicateSheet(
              insightId = sheet.insightId,
              initialKey = documentId.relativePath,
            ),
          )
        }
        true
      }
      is ActiveFileInsightSheet.Deadline -> {
        if (sheet.documentId != documentId || !FileVisualKind.isInlineImage(sheet.sourceFileName, sheet.sourceType)) {
          return false
        }
        val knownEntry = state.files.firstOrNull { it.relativePath == documentId.relativePath }
          ?: state.typeFiles.firstOrNull { it.relativePath == documentId.relativePath }
          ?: state.activeDossier?.files?.firstOrNull { it.relativePath == documentId.relativePath }
        val item = SfmImageViewerItem(
          key = documentId.relativePath,
          file = knownEntry?.file ?: fileStorage.resolveFile(documentId),
          displayName = sheet.sourceFileName,
          subtitle = knownEntry?.parentLabel?.takeIf { it.isNotBlank() } ?: deriveSourceLabel(documentId.relativePath),
          lastModifiedEpochMillis = knownEntry?.lastModifiedEpochMillis ?: sheet.sourceLastModifiedEpochMillis,
          sizeBytes = knownEntry?.sizeBytes ?: sheet.sourceSizeBytes,
          isSelectedForTrash = null,
        )
        _uiState.update {
          it.copy(
            imageViewer = FilesImageViewerState.Collection(
              items = listOf(item),
              initialKey = documentId.relativePath,
              formatSubtitlesLazily = true,
            ),
          )
        }
        true
      }
      null -> false
    }
  }

  fun dismissImageViewer() {
    _uiState.update { it.copy(imageViewer = null) }
  }

  private fun FilesUiState.withoutInsightSheet(): FilesUiState = copy(
    activeInsightSheet = null,
    imageViewer = if (imageViewer is FilesImageViewerState.DuplicateSheet) null else imageViewer,
  )

  fun toggleDuplicateSheetMember(documentId: DocumentId) {
    _uiState.update { state ->
      val sheet = state.activeInsightSheet as? ActiveFileInsightSheet.Duplicate ?: return@update state
      val updated = sheet.copy(
        members = sheet.members.map { member ->
          if (member.documentId == documentId) {
            member.copy(isSelectedForTrash = !member.isSelectedForTrash)
          } else {
            member
          }
        },
      )
      state.copy(activeInsightSheet = updated)
    }
  }

  fun ignoreInsight(
    insightId: InsightId,
    kind: FileBadgeKind,
    onResolveInsights: (Collection<InsightId>) -> Unit = {},
  ) {
    _uiState.update { it.withoutInsightSheet() }
    viewModelScope.launch {
      appScope.async {
        insightRepository.updateStatus(insightId, InsightStatus.DISMISSED)
        onResolveInsights(listOf(insightId))
        logcat(LOG_TAG, LogPriority.INFO) { "Ignored insight from Files sheet: id=${insightId.value}" }
      }.await()
      val message = if (kind == FileBadgeKind.DEADLINE) "Ignored reminder" else "Ignored duplicate group"
      showMessage(message)
    }
  }

  fun markDeadlineAddedToCalendar(
    insightId: InsightId,
    onResolveInsights: (Collection<InsightId>) -> Unit = {},
  ) {
    _uiState.update { it.withoutInsightSheet() }
    viewModelScope.launch {
      appScope.async {
        insightRepository.updateStatus(insightId, InsightStatus.DONE)
        onResolveInsights(listOf(insightId))
        logcat(LOG_TAG, LogPriority.INFO) { "Marked deadline added to calendar from Files: id=${insightId.value}" }
      }.await()
    }
  }

  fun trashDuplicateSheetSelection(onResolveInsights: (Collection<InsightId>) -> Unit = {}) {
    val sheet = _uiState.value.activeInsightSheet as? ActiveFileInsightSheet.Duplicate ?: return
    val selectedMembers = sheet.members.filter { it.isSelectedForTrash }
    if (selectedMembers.isEmpty()) return
    val allMemberIds = sources.value.semantic.insights
      .firstOrNull { it.id == sheet.insightId }
      ?.documentIds
      ?.toSet()
      ?: sheet.members.map { it.documentId }.toSet()
    val now = clockMillis()
    val items = selectedMembers.map { member ->
      val file = fileStorage.resolveFile(member.documentId)
      FileEntryItem(
        file = file,
        documentId = member.documentId,
        name = member.displayName,
        isDirectory = false,
        documentType = member.type,
        sizeBytes = member.sizeBytes,
        childCount = null,
        lastModifiedEpochMillis = now,
        parentLabel = member.sourceLabel,
        relativePath = member.documentId.relativePath,
      )
    }
    _uiState.update { it.withoutInsightSheet() }
    trashItemsInternal(
      items = items,
      insightToResolve = sheet.insightId to allMemberIds,
      onResolveInsights = onResolveInsights,
    )
  }

  fun openRenameDialog(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = null, renameTarget = item) }
  }

  fun dismissRenameDialog() {
    _uiState.update { it.copy(renameTarget = null) }
  }

  fun confirmRename(item: FileEntryItem, newName: String) {
    val trimmed = newName.trim()
    _uiState.update { it.copy(renameTarget = null) }
    if (trimmed.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Rejected blank rename target for ${item.relativePath}" }
      showMessage("Name cannot be empty")
      return
    }
    viewModelScope.launch {
      val renamed = appScope.async {
        val result = fileStorage.renameFile(item.file, trimmed)
        if (result != null) {
          logcat(LogPriority.INFO) { "Rename committed: ${item.relativePath} -> ${result.name}" }
        } else {
          logcat(LogPriority.WARN) { "Rename failed: ${item.relativePath} -> $trimmed" }
        }
        result
      }.await()
      if (renamed != null) {
        showMessage("Renamed to ${renamed.name}")
        indexSyncTrigger.requestImmediateSync()
        refresh()
      } else {
        showMessage("Could not rename ${item.name}")
      }
    }
  }

  fun openDetailsDialog(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = null, detailsTarget = item) }
  }

  fun dismissDetailsDialog() {
    _uiState.update { it.copy(detailsTarget = null) }
  }

  fun openFolderPicker(item: FileEntryItem, mode: FolderPickerMode) {
    _uiState.update { it.copy(actionSheetItem = null) }
    openFolderPickerFor(listOf(item), mode)
  }

  fun openBatchFolderPicker(mode: FolderPickerMode) {
    val items = _uiState.value.selectedItems
    if (items.isEmpty()) return
    openFolderPickerFor(items, mode)
  }

  private fun openFolderPickerFor(items: List<FileEntryItem>, mode: FolderPickerMode) {
    folderPickerJob?.cancel()
    folderPickerJob = viewModelScope.launch {
      val startDir = withContext(ioDispatcher) {
        items.first().file.parentFile?.takeIf { it.isDirectory } ?: storageRoot
      }
      loadFolderPickerDirectory(items = items, mode = mode, directory = startDir)
    }
  }

  fun navigateFolderPicker(directory: File) {
    val picker = _uiState.value.folderPicker ?: return
    folderPickerJob?.cancel()
    folderPickerJob = viewModelScope.launch {
      loadFolderPickerDirectory(items = picker.sources, mode = picker.mode, directory = directory)
    }
  }

  fun navigateFolderPickerUp() {
    val picker = _uiState.value.folderPicker ?: return
    val parent = picker.currentDirectory.parentFile ?: return
    navigateFolderPicker(parent)
  }

  fun dismissFolderPicker() {
    folderPickerJob?.cancel()
    _uiState.update { it.copy(folderPicker = null) }
    syncWatchedFolderPickerDirectory()
  }

  fun confirmFolderPicker() {
    val picker = _uiState.value.folderPicker ?: return
    if (!picker.canConfirmHere) return
    val currentDir = _uiState.value.currentDirectory
    val movingOutOfCurrentDir = picker.mode == FolderPickerMode.MOVE && picker.currentDirectory != currentDir
    val moveOpId = if (movingOutOfCurrentDir) {
      val opId = mutationOpIds.getAndIncrement()
      val movedPaths = picker.sources.mapTo(HashSet()) { it.relativePath }
      val movedDirPrefixes = picker.sources
        .filter { it.isDirectory }
        .mapTo(HashSet()) { "${it.relativePath}/" }
      currentDirectoryJob?.cancel()
      scannedBucketsJob?.cancel()
      val pendingMove = PendingMoveOp(opId = opId, paths = movedPaths, dirPrefixes = movedDirPrefixes)
      sources.update { src ->
        src.copy(
          mutations = src.mutations.copy(
            pendingMoveOps = src.mutations.pendingMoveOps + (opId to pendingMove),
          ),
        )
      }
      opId
    } else {
      null
    }
    folderPickerJob?.cancel()
    _uiState.update { it.copy(folderPicker = null, selectedPaths = emptySet()) }
    syncWatchedFolderPickerDirectory()
    val targetLabel = picker.currentDirectory.name.ifBlank { "Internal storage" }
    viewModelScope.launch {
      val outcome = appScope.async { executeFolderPickerOperation(picker, targetLabel) }.await()
      if (moveOpId != null) {
        val commitNow = clockMillis()
        sources.update { src ->
          val remainingMoves = src.mutations.pendingMoveOps - moveOpId
          if (outcome.movedPaths.isEmpty()) {
            src.copy(
              mutations = src.mutations.copy(pendingMoveOps = remainingMoves),
              nowEpochMillis = commitNow,
            )
          } else {
            val nextDocs = src.scanned.rawDocs.filterNot { doc ->
              isRemovedByMove(doc.id.relativePath, outcome.movedPaths, outcome.movedDirPrefixes)
            }
            val nextFolders = src.directory.rawFolders.filterNot { item ->
              isRemovedByMove(item.relativePath, outcome.movedPaths, outcome.movedDirPrefixes)
            }
            val nextFiles = src.directory.rawFiles.filterNot { item ->
              isRemovedByMove(item.relativePath, outcome.movedPaths, outcome.movedDirPrefixes)
            }
            src.copy(
              directory = src.directory.copy(rawFolders = nextFolders, rawFiles = nextFiles),
              scanned = src.scanned.copy(rawDocs = nextDocs),
              mutations = src.mutations.copy(pendingMoveOps = remainingMoves),
              nowEpochMillis = commitNow,
            )
          }
        }
      }
      val verb = if (picker.mode == FolderPickerMode.MOVE) "Moved" else "Copied"
      val message = when {
        outcome.succeededCount == 0 -> "Could not ${verb.lowercase()} selected items"
        picker.sources.size == 1 -> "$verb ${picker.sources.first().name} to $targetLabel"
        else -> "$verb ${outcome.succeededCount} items to $targetLabel"
      }
      showMessage(message)
      if (outcome.succeededCount > 0) {
        indexSyncTrigger.requestImmediateSync()
      }
      refresh()
    }
  }

  private suspend fun executeFolderPickerOperation(
    picker: FolderPickerState,
    targetLabel: String,
  ): FolderPickerOutcome = withContext(ioDispatcher) {
    var count = 0
    val movedPaths = HashSet<String>()
    val movedDirPrefixes = HashSet<String>()
    for (source in picker.sources) {
      val result = try {
        when (picker.mode) {
          FolderPickerMode.MOVE -> fileStorage.moveFile(source.file, picker.currentDirectory)
          FolderPickerMode.COPY -> fileStorage.copyFile(source.file, picker.currentDirectory)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: IllegalArgumentException) {
        logcat(LogPriority.WARN) {
          "Folder picker ${picker.mode} rejected for ${source.relativePath}: ${e.asLog()}"
        }
        null
      }
      if (result != null) {
        count++
        if (picker.mode == FolderPickerMode.MOVE) {
          movedPaths.add(source.relativePath)
          if (source.isDirectory) {
            movedDirPrefixes.add("${source.relativePath}/")
          }
        }
      } else {
        logcat(LogPriority.WARN) {
          "Folder picker ${picker.mode} failed: ${source.relativePath} -> $targetLabel"
        }
      }
    }
    logcat(LogPriority.INFO) {
      "Folder picker ${picker.mode} committed: requested=${picker.sources.size}, " +
        "succeeded=$count, target=$targetLabel"
    }
    FolderPickerOutcome(
      succeededCount = count,
      movedPaths = movedPaths,
      movedDirPrefixes = movedDirPrefixes,
    )
  }

  fun trashItem(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = null) }
    val docId = item.documentId
    if (docId == null) {
      logcat(LogPriority.WARN) { "Rejected trash for non-storage entry: name=${item.name}" }
      showMessage("Only items inside storage can be moved to Trash")
      return
    }
    trashItemsInternal(listOf(item))
  }

  fun trashSelectedItems() {
    val itemsToTrash = _uiState.value.selectedItems.filter { it.documentId != null }
    if (itemsToTrash.isEmpty()) {
      _uiState.update { it.copy(selectedPaths = emptySet()) }
      logcat(LogPriority.DEBUG) { "Ignored batch trash with zero eligible items" }
      showMessage("Only items inside storage can be moved to Trash")
      return
    }
    trashItemsInternal(itemsToTrash, clearSelection = true)
  }

  private fun trashItemsInternal(
    items: List<FileEntryItem>,
    insightToResolve: Pair<InsightId, Set<DocumentId>>? = null,
    onResolveInsights: (Collection<InsightId>) -> Unit = {},
    clearSelection: Boolean = false,
  ) {
    val eligible = items.filter { it.documentId != null }
    if (eligible.isEmpty()) return
    val now = clockMillis()
    val opId = mutationOpIds.getAndIncrement()
    val targetIds = eligible.mapNotNull { it.documentId }.toSet()
    val targetPaths = eligible.map { it.relativePath }.toSet()
    val dirPrefixes = eligible.filter { it.isDirectory }.map { "${it.relativePath}/" }.toSet()
    val optimisticEntries = LinkedHashMap<DocumentId, TrashedEntryItem>(eligible.size)
    for (item in eligible) {
      val docId = checkNotNull(item.documentId)
      optimisticEntries[docId] = TrashedEntryItem(
        document = TrashedDocument(
          id = docId,
          displayName = item.name,
          originalPath = item.relativePath,
          trashedAtEpochMillis = now,
          sizeBytes = item.sizeBytes ?: 0L,
          isDirectory = item.isDirectory,
        ),
        documentType = if (item.isDirectory) DocumentType.OTHER else item.documentType,
        daysRemaining = computeTrashDaysRemaining(now, now),
      )
    }

    currentDirectoryJob?.cancel()
    scannedBucketsJob?.cancel()
    hydrationJob?.cancel()
    beginTrashMutation()

    val previouslyHidden = sources.value.mutations.hiddenDocumentFilter()
    // Apply optimistic removal and selection clear atomically so grid tiles do not pop back before disappearing.
    _uiState.update { state ->
      val nextFolders = state.folders.filterNot { isRemovedByTrash(it, targetIds, targetPaths, dirPrefixes) }
      val nextFiles = state.files.filterNot { isRemovedByTrash(it, targetIds, targetPaths, dirPrefixes) }
      val nextTypeFiles = state.typeFiles.filterNot { isRemovedByTrash(it, targetIds, targetPaths, dirPrefixes) }
      val nextDossiers = state.dossiers.mapNotNull { dossier ->
        val remaining = dossier.files.filterNot { isRemovedByTrash(it, targetIds, targetPaths, dirPrefixes) }
        when {
          remaining.size == dossier.files.size -> dossier
          remaining.isEmpty() -> null
          else -> {
            val remainingFolders = remaining.map { it.parentLabel }.filter { it.isNotBlank() }.distinct()
            dossier.copy(
              fileCount = remaining.size,
              folderCount = remainingFolders.size.coerceAtLeast(1),
              sourceLabels = remainingFolders,
              files = remaining,
            )
          }
        }
      }
      val nextActiveDossier = state.activeDossierId?.let { id -> nextDossiers.firstOrNull { it.id == id } }
      val nextActiveDossierId = if (state.activeDossierId != null && nextActiveDossier == null) {
        null
      } else {
        state.activeDossierId
      }
      val nextSelectedPaths = if (clearSelection) emptySet() else state.selectedPaths - targetPaths
      state.copy(
        folders = nextFolders,
        files = nextFiles,
        typeFiles = nextTypeFiles,
        dossiers = nextDossiers,
        activeDossierId = nextActiveDossierId,
        activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, nextActiveDossier),
        selectedPaths = nextSelectedPaths,
      )
    }
    val pendingOp = PendingTrashOp(
      opId = opId,
      targetIds = targetIds,
      targetPaths = targetPaths,
      dirPrefixes = dirPrefixes,
      optimisticEntries = optimisticEntries,
    )
    sources.update { src ->
      src.copy(
        mutations = src.mutations.copy(
          pendingTrashOps = src.mutations.pendingTrashOps + (opId to pendingOp),
        ),
        nowEpochMillis = now,
      )
    }

    viewModelScope.launch {
      val outcome = try {
        val result = appScope.async {
          withContext(ioDispatcher) {
            val trashedDocs = mutableListOf<TrashedDocument>()
            val failedIds = mutableListOf<DocumentId>()
            for (item in eligible) {
              val docId = item.documentId ?: continue
              try {
                trashedDocs.add(fileStorage.trashDocument(docId, now))
              } catch (e: CancellationException) {
                throw e
              } catch (e: IOException) {
                failedIds.add(docId)
                logcat(LogPriority.WARN) { "Trash failed for ${docId.relativePath}: ${e.asLog()}" }
              } catch (e: SecurityException) {
                failedIds.add(docId)
                logcat(LogPriority.WARN) { "Trash denied for ${docId.relativePath}: ${e.asLog()}" }
              }
            }
            val trashedIdSet = trashedDocs.mapTo(HashSet()) { it.id }
            val resolvedInsights = mutableListOf<InsightId>()
            if (insightToResolve != null) {
              val (insightId, allMemberIds) = insightToResolve
              val remainingCount = allMemberIds.count { it !in trashedIdSet && !previouslyHidden(it) }
              if (allMemberIds.size >= 2 && trashedIdSet.isNotEmpty() && remainingCount <= 1) {
                insightRepository.updateStatus(insightId, InsightStatus.DONE)
                resolvedInsights.add(insightId)
                onResolveInsights(resolvedInsights)
              }
            }
            logcat(LogPriority.INFO) {
              "Batch trash committed: requested=${eligible.size}, trashed=${trashedDocs.size}, " +
                "failed=${failedIds.size}, resolvedInsights=${resolvedInsights.size}"
            }
            TrashBatchOutcome(
              trashedDocs = trashedDocs,
              failedIds = failedIds.toSet(),
              resolvedInsightIds = resolvedInsights,
            )
          }
        }.await()

        val succeededIds = result.trashedDocs.mapTo(HashSet()) { it.id }
        val succeededDirPrefixes = result.trashedDocs
          .filter { it.isDirectory }
          .mapTo(HashSet()) { "${it.id.relativePath}/" }
        val succeededPaths = eligible
          .filter { it.documentId in succeededIds }
          .mapTo(HashSet()) { it.relativePath }
        val commitNow = clockMillis()

        sources.update { src ->
          val remainingOps = src.mutations.pendingTrashOps - opId
          if (succeededIds.isEmpty()) {
            src.copy(
              mutations = src.mutations.copy(pendingTrashOps = remainingOps),
              nowEpochMillis = commitNow,
            )
          } else {
            val nextDocs = src.scanned.rawDocs.filterNot { doc ->
              doc.id in succeededIds ||
                succeededDirPrefixes.any { prefix -> doc.id.relativePath.startsWith(prefix) }
            }
            val nextFolders = src.directory.rawFolders.filterNot { item ->
              isRemovedByTrash(item, succeededIds, succeededPaths, succeededDirPrefixes)
            }
            val nextFiles = src.directory.rawFiles.filterNot { item ->
              isRemovedByTrash(item, succeededIds, succeededPaths, succeededDirPrefixes)
            }
            val nextDiskTrashed = result.trashedDocs + src.mutations.diskTrashed.filterNot { it.id in succeededIds }
            src.copy(
              directory = src.directory.copy(rawFolders = nextFolders, rawFiles = nextFiles),
              scanned = src.scanned.copy(rawDocs = nextDocs),
              mutations = src.mutations.copy(
                diskTrashed = nextDiskTrashed,
                pendingTrashOps = remainingOps,
              ),
              nowEpochMillis = commitNow,
            )
          }
        }
        result
      } finally {
        endTrashMutation()
      }

      if (outcome.trashedDocs.isNotEmpty()) {
        val trashedPairs = outcome.trashedDocs.map { it.id to it.displayName }
        _uiState.update { state ->
          state.copy(
            snackbarEvent = FilesSnackbarEvent.UndoTrash(
              id = snackbarIds.getAndIncrement(),
              trashedItems = trashedPairs,
              resolvedInsightIds = outcome.resolvedInsightIds,
            ),
          )
        }
        indexSyncTrigger.requestImmediateSync()
        if (outcome.failedIds.isNotEmpty()) {
          refresh()
        } else {
          loadTrash()
          if (!sources.value.scanned.hasLoadedFromDisk) {
            loadScannedBuckets(forceRefresh = false)
          }
        }
      } else {
        showMessage("Could not move items to Trash")
        refresh()
      }
    }
  }

  fun undoTrash(
    items: List<Pair<DocumentId, String>>,
    resolvedInsightIds: List<InsightId> = emptyList(),
  ) {
    if (items.isEmpty()) return
    val targetIds = items.map { it.first }.toSet()
    val opId = mutationOpIds.getAndIncrement()
    val restoredDirPrefixes = _uiState.value.trashedItems
      .filter { it.document.id in targetIds && it.document.isDirectory }
      .mapTo(HashSet()) { "${it.document.id.relativePath}/" }
    val now = clockMillis()

    val hadInFlightScan = scannedBucketsJob?.isActive == true
    scannedBucketsJob?.cancel()
    hydrationJob?.cancel()
    beginTrashMutation()
    sources.update { src ->
      val nextPurgedIds = src.mutations.purgedDocIds.filterNotTo(HashSet()) { id ->
        id in targetIds || restoredDirPrefixes.any { prefix -> id.relativePath.startsWith(prefix) }
      }
      val nextPurgedPrefixes = src.mutations.purgedDirPrefixes - restoredDirPrefixes
      src.copy(
        mutations = src.mutations.copy(
          pendingRestoreOps = src.mutations.pendingRestoreOps + (opId to PendingRestoreOp(opId, targetIds)),
          purgedDocIds = nextPurgedIds,
          purgedDirPrefixes = nextPurgedPrefixes,
        ),
        nowEpochMillis = now,
      )
    }

    viewModelScope.launch {
      val (restoredIds, needsDirectoryOrPartialRescan) = try {
        val result = appScope.async {
          withContext(ioDispatcher) {
            val restored = mutableListOf<DocumentId>()
            for ((docId, _) in items) {
              if (fileStorage.restoreDocument(docId)) {
                restored.add(docId)
              } else {
                logcat(LogPriority.WARN) { "Restore failed: path=${docId.relativePath}" }
              }
            }
            if (restored.isNotEmpty()) {
              for (insightId in resolvedInsightIds) {
                insightRepository.updateStatus(insightId, InsightStatus.SEEN)
              }
            }
            logcat(LogPriority.INFO) {
              "Batch restore committed: requested=${items.size}, restored=${restored.size}, " +
                "reopenedInsights=${if (restored.isNotEmpty()) resolvedInsightIds.size else 0}"
            }
            restored
          }
        }.await()

        val (restoredDocs, restoredDirectory) = if (result.isNotEmpty()) {
          withContext(ioDispatcher) {
            val docs = mutableListOf<DocumentMetadata>()
            var sawDirectory = false
            for (docId in result) {
              val file = fileStorage.resolveFile(docId)
              when {
                file.isDirectory -> sawDirectory = true
                file.isFile -> docs.add(
                  DocumentMetadata(
                    id = docId,
                    displayName = file.name,
                    type = DocumentTypeResolver.resolve(file.name),
                    sizeBytes = file.length().coerceAtLeast(0L),
                    lastModifiedEpochMillis = file.lastModified(),
                    extractionStatus = ExtractionStatus.PENDING,
                  ),
                )
              }
            }
            docs to sawDirectory
          }
        } else {
          emptyList<DocumentMetadata>() to false
        }

        val restoredIdSet = result.toSet()
        val restoredDocIds = restoredDocs.mapTo(HashSet()) { it.id }
        val commitNow = clockMillis()
        sources.update { src ->
          val nextDiskTrashed = if (restoredIdSet.isEmpty()) {
            src.mutations.diskTrashed
          } else {
            src.mutations.diskTrashed.filterNot { it.id in restoredIdSet }
          }
          val nextDocs = if (restoredDocs.isEmpty()) {
            src.scanned.rawDocs
          } else {
            src.scanned.rawDocs.filterNot { it.id in restoredDocIds } + restoredDocs
          }
          src.copy(
            scanned = src.scanned.copy(rawDocs = nextDocs),
            mutations = src.mutations.copy(
              diskTrashed = nextDiskTrashed,
              pendingRestoreOps = src.mutations.pendingRestoreOps - opId,
            ),
            nowEpochMillis = commitNow,
          )
        }
        result to (restoredDirectory || result.size < items.size)
      } finally {
        endTrashMutation()
      }

      val message = when {
        restoredIds.isEmpty() -> "Could not restore items"
        items.size == 1 -> "Restored ${items.first().second}"
        else -> "Restored ${restoredIds.size} items"
      }
      showMessage(message)
      if (restoredIds.isNotEmpty()) {
        indexSyncTrigger.requestImmediateSync()
      }
      loadCurrentDirectory()
      loadTrash()
      if (hadInFlightScan || !sources.value.scanned.hasLoadedFromDisk || needsDirectoryOrPartialRescan) {
        loadScannedBuckets(forceRefresh = needsDirectoryOrPartialRescan)
      }
    }
  }

  fun restoreTrashedDocument(item: TrashedEntryItem) {
    undoTrash(listOf(item.document.id to item.document.displayName))
  }

  fun requestEmptyTrash() {
    if (_uiState.value.trashedItems.isNotEmpty()) {
      _uiState.update { it.copy(showEmptyTrashDialog = true) }
    }
  }

  fun dismissEmptyTrash() {
    _uiState.update { it.copy(showEmptyTrashDialog = false) }
  }

  fun confirmEmptyTrash() {
    _uiState.update { it.copy(showEmptyTrashDialog = false) }
    val currentMutations = sources.value.mutations
    if (emptyTrashJob?.isActive == true &&
      currentMutations.diskTrashed.isEmpty() &&
      currentMutations.pendingTrashOps.isEmpty()
    ) {
      return
    }
    val allTrashed = currentMutations.diskTrashed +
      currentMutations.pendingTrashOps.values.flatMap { op -> op.optimisticEntries.values.map { it.document } } +
      _uiState.value.trashedItems.map { it.document }
    val purgedIds = allTrashed.mapTo(HashSet()) { it.id }
    val purgedPrefixes = allTrashed
      .filter { it.isDirectory }
      .mapTo(HashSet()) { "${it.id.relativePath}/" }
    val now = clockMillis()
    beginTrashMutation()
    sources.update { src ->
      src.copy(
        mutations = src.mutations.copy(
          diskTrashed = emptyList(),
          purgedDocIds = src.mutations.purgedDocIds + purgedIds,
          purgedDirPrefixes = src.mutations.purgedDirPrefixes + purgedPrefixes,
        ),
        nowEpochMillis = now,
      )
    }
    emptyTrashJob = viewModelScope.launch {
      val removedCount = try {
        appScope.async {
          withContext(ioDispatcher) {
            val count = fileStorage.emptyTrash()
            logcat(LogPriority.INFO) { "Empty Trash committed: purged=$count" }
            count
          }
        }.await()
      } finally {
        endTrashMutation()
      }
      showMessage(if (removedCount == 1) "Deleted 1 item" else "Deleted $removedCount items")
      loadTrash()
      loadCurrentDirectory()
    }
  }

  fun showMessage(text: String) {
    _uiState.update { state ->
      state.copy(snackbarEvent = FilesSnackbarEvent.Message(id = snackbarIds.getAndIncrement(), text = text))
    }
  }

  fun consumeSnackbar(id: Long) {
    _uiState.update { state ->
      if (state.snackbarEvent?.id == id) state.copy(snackbarEvent = null) else state
    }
  }

  private fun loadCurrentDirectory(): Job {
    val currentDir = sources.value.directory.directory
    return loadDirectory(targetDirectory = currentDir, updateNavigationState = false)
  }

  private fun loadDirectory(
    targetDirectory: File,
    updateNavigationState: Boolean,
    clearSelectedType: Boolean = false,
  ): Job {
    currentDirectoryJob?.cancel()
    if (clearSelectedType) {
      selectType(null)
    }
    val job = viewModelScope.launch {
      val startMark = TimeSource.Monotonic.markNow()
      val loaded = withContext(ioDispatcher) {
        val rootCanonical = storageRoot.canonicalFile
        val rawTarget = targetDirectory.canonicalFile
        val isAllowed = rawTarget == rootCanonical ||
          rawTarget.path.startsWith(rootCanonical.path + File.separator)
        val dirCanonical = if (updateNavigationState) {
          if (!isAllowed || !rawTarget.isDirectory) {
            logcat(LogPriority.WARN) {
              "Rejected directory navigation: name=${targetDirectory.name}, allowed=$isAllowed, " +
                "isDir=${rawTarget.isDirectory}"
            }
            return@withContext null
          }
          rawTarget
        } else {
          resolveNearestExistingDirectory(rawTarget, rootCanonical)
        }
        val dirRelative = if (dirCanonical == rootCanonical) {
          ""
        } else {
          dirCanonical.relativeTo(rootCanonical).invariantSeparatorsPath
        }
        val parentLabel = if (dirCanonical == rootCanonical) "Internal storage" else dirCanonical.name
        val rawEntries = fileStorage.listDirectory(dirCanonical).filter { !it.name.startsWith(".") }
        val folders = mutableListOf<FileEntryItem>()
        val files = mutableListOf<FileEntryItem>()
        for (entry in rawEntries) {
          val item = buildRawEntryItem(entry, rootCanonical, dirRelative, parentLabel)
          if (item.isDirectory) folders.add(item) else files.add(item)
        }
        val storageSummary = storageSummaryProvider(rootCanonical)
        RawDirectoryState(
          directory = dirCanonical,
          isAtStorageRoot = dirCanonical == rootCanonical,
          breadcrumbs = buildBreadcrumbs(rootCanonical, dirCanonical),
          storageSummary = storageSummary,
          rawFolders = folders,
          rawFiles = files,
          isLoaded = true,
        ) to clockMillis()
      } ?: return@launch
      val (dirState, now) = loaded
      logcat(LogPriority.DEBUG) {
        "Loaded directory: name=${dirState.directory.name}, folders=${dirState.rawFolders.size}, " +
          "files=${dirState.rawFiles.size}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      if (updateNavigationState) {
        _uiState.update { state ->
          state.copy(
            activeLens = FilesLens.FOLDERS,
            activeDossierId = null,
            selectedPaths = emptySet(),
          )
        }
        if (pendingScanRefreshOnLensExit.getAndSet(false)) {
          loadScannedBuckets(forceRefresh = true)
        }
      }
      sources.update { src ->
        if (dirState == src.directory) {
          if (now == src.nowEpochMillis) src else src.copy(nowEpochMillis = now)
        } else {
          src.copy(
            directory = dirState,
            nowEpochMillis = now,
          )
        }
      }
      syncWatchedDirectory(rearmIfInactive = true)
    }
    currentDirectoryJob = job
    return job
  }

  private fun loadScannedBuckets(forceRefresh: Boolean = false): Job? {
    if (forceRefresh) {
      pendingScanRefreshOnLensExit.set(false)
    }
    val currentScanned = sources.value.scanned
    if (!forceRefresh) {
      val alreadyAppliedFresh = currentScanned.hasLoadedFromDisk &&
        fileStorage.hasFreshScanSnapshot &&
        fileStorage.scannedDocumentsVersion == currentScanned.snapshotVersion
      val inFlightScan = scannedBucketsJob?.isActive == true && !fileStorage.hasFreshScanSnapshot
      if (alreadyAppliedFresh || inFlightScan) {
        return scannedBucketsJob
      }
    }
    scannedBucketsJob?.cancel()
    hydrationJob?.cancel()
    val reqId = scanRequestIds.getAndIncrement()
    sources.update { src ->
      src.copy(
        scanned = src.scanned.copy(
          isScanInFlight = true,
          scanRequestId = reqId,
        ),
      )
    }
    if (!sources.value.scanned.hasLoadedFromDisk && !fileStorage.hasFreshScanSnapshot) {
      hydrationJob = viewModelScope.launch {
        val hydrated = documentIndexer.getIndexedMetadata()
        if (hydrated.isNotEmpty()) {
          val now = clockMillis()
          sources.update { src ->
            if (src.scanned.hasLoadedFromDisk) {
              src
            } else {
              src.copy(
                scanned = src.scanned.copy(rawDocs = hydrated),
                nowEpochMillis = now,
              )
            }
          }
        }
      }
    }
    val job = viewModelScope.launch {
      try {
        val startMark = TimeSource.Monotonic.markNow()
        val rawDocs = fileStorage.getScannedDocuments(forceRefresh = forceRefresh)
        val snapshotVersion = fileStorage.scannedDocumentsVersion
        hydrationJob?.cancel()
        val diskIds = if (sources.value.mutations.purgedDocIds.isNotEmpty()) {
          withContext(defaultDispatcher) { rawDocs.mapTo(HashSet()) { it.id } }
        } else {
          emptySet()
        }
        val now = clockMillis()
        sources.update { src ->
          val nextPurged = if (diskIds.isEmpty()) {
            src.mutations.purgedDocIds
          } else {
            src.mutations.purgedDocIds - diskIds
          }
          val effectiveDocs = if (rawDocs == src.scanned.rawDocs) src.scanned.rawDocs else rawDocs
          src.copy(
            scanned = ScannedCorpusState(
              rawDocs = effectiveDocs,
              hasLoadedFromDisk = true,
              snapshotVersion = snapshotVersion,
              isScanInFlight = false,
              scanRequestId = reqId,
            ),
            mutations = src.mutations.copy(purgedDocIds = nextPurged),
            nowEpochMillis = now,
          )
        }
        logcat(LogPriority.DEBUG) {
          "Loaded type buckets: docs=${rawDocs.size}, snapshotVersion=$snapshotVersion, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
      } catch (ce: CancellationException) {
        sources.update { src ->
          if (src.scanned.scanRequestId == reqId && src.scanned.isScanInFlight) {
            src.copy(scanned = src.scanned.copy(isScanInFlight = false))
          } else {
            src
          }
        }
        throw ce
      }
    }
    scannedBucketsJob = job
    return job
  }

  private fun beginTrashMutation() {
    inFlightTrashMutations.incrementAndGet()
    trashMutationEpoch.incrementAndGet()
    trashJob?.cancel()
  }

  private fun endTrashMutation() {
    trashMutationEpoch.incrementAndGet()
    inFlightTrashMutations.decrementAndGet()
  }

  private fun loadTrash(): Job {
    trashJob?.cancel()
    val job = viewModelScope.launch {
      if (inFlightTrashMutations.get() > 0) return@launch
      val readEpoch = trashMutationEpoch.get()
      if (inFlightTrashMutations.get() > 0) return@launch
      val startMark = TimeSource.Monotonic.markNow()
      val (rawTrashed, trashDirExists) = withContext(ioDispatcher) {
        fileStorage.listTrashedDocuments() to storageRootProvider.trashDirectory.isDirectory
      }
      if (inFlightTrashMutations.get() > 0 || trashMutationEpoch.get() != readEpoch) {
        return@launch
      }
      val now = clockMillis()
      logcat(LogPriority.DEBUG) {
        "Loaded trash: items=${rawTrashed.size}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      sources.update { src ->
        val effectiveTrashed = if (rawTrashed == src.mutations.diskTrashed) {
          src.mutations.diskTrashed
        } else {
          rawTrashed
        }
        src.copy(
          mutations = src.mutations.copy(diskTrashed = effectiveTrashed),
          nowEpochMillis = now,
        )
      }
      if (_uiState.value.activeLens == FilesLens.TRASH && trashDirExists) {
        syncWatchedDirectory(rearmIfInactive = true)
      }
    }
    trashJob = job
    return job
  }

  private suspend fun loadFolderPickerDirectory(
    items: List<FileEntryItem>,
    mode: FolderPickerMode,
    directory: File,
  ) {
    val state = buildFolderPickerState(items = items, mode = mode, directory = directory)
    _uiState.update { it.copy(folderPicker = state) }
    syncWatchedFolderPickerDirectory()
  }

  private suspend fun buildFolderPickerState(
    items: List<FileEntryItem>,
    mode: FolderPickerMode,
    directory: File,
  ): FolderPickerState = withContext(ioDispatcher) {
    val rootCanonical = storageRoot.canonicalFile
    val target = resolveNearestExistingDirectory(directory, rootCanonical)
    val excludedDirs = items.filter { it.isDirectory }.map { it.file.canonicalFile }
    val subdirs = fileStorage.listDirectory(target).filter { child ->
      if (!child.isDirectory || child.name.startsWith(".")) return@filter false
      val childCanon = child.canonicalFile
      excludedDirs.none { excluded ->
        childCanon == excluded || childCanon.path.startsWith(excluded.path + File.separator)
      }
    }
    val canConfirmHere = mode == FolderPickerMode.COPY || items.any { it.file.canonicalFile.parentFile != target }
    FolderPickerState(
      mode = mode,
      sources = items,
      currentDirectory = target,
      breadcrumbs = buildBreadcrumbs(rootCanonical, target),
      subdirectories = subdirs,
      canConfirmHere = canConfirmHere,
    )
  }

  private fun resolveNearestExistingDirectory(target: File, rootCanonical: File): File {
    val rootPrefix = rootCanonical.path + File.separator
    var candidate: File? = target.canonicalFile
    while (candidate != null) {
      val inBounds = candidate == rootCanonical || candidate.path.startsWith(rootPrefix)
      if (!inBounds) return rootCanonical
      if (candidate.isDirectory) return candidate
      if (candidate == rootCanonical) return rootCanonical
      candidate = candidate.parentFile?.canonicalFile
    }
    return rootCanonical
  }

  private fun buildRawEntryItem(
    file: File,
    rootCanonical: File,
    dirRelative: String,
    parentName: String,
  ): FileEntryItem {
    val relativePath: String
    val docId: DocumentId?
    if (Files.isSymbolicLink(file.toPath())) {
      val canonical = file.canonicalFile
      val rootPrefix = rootCanonical.path + File.separator
      if (canonical.path.startsWith(rootPrefix)) {
        relativePath = canonical.relativeTo(rootCanonical).invariantSeparatorsPath
        docId = DocumentId(relativePath)
      } else {
        relativePath = file.name
        docId = null
      }
    } else {
      relativePath = if (dirRelative.isEmpty()) file.name else "$dirRelative/${file.name}"
      docId = DocumentId(relativePath)
    }
    val childCount = if (file.isDirectory) file.listFiles { _, name -> !name.startsWith(".") }?.size else null
    return FileEntryItem(
      file = file,
      documentId = docId,
      name = file.name,
      isDirectory = file.isDirectory,
      documentType = if (file.isDirectory) DocumentType.OTHER else DocumentTypeResolver.resolve(file.name),
      sizeBytes = if (file.isDirectory) null else file.length().coerceAtLeast(0L),
      childCount = childCount,
      lastModifiedEpochMillis = file.lastModified(),
      parentLabel = parentName,
      relativePath = relativePath,
    )
  }

  private fun isRemovedByTrash(
    item: FileEntryItem,
    succeededIds: Set<DocumentId>,
    succeededPaths: Set<String>,
    succeededDirPrefixes: Set<String>,
  ): Boolean = item.documentId in succeededIds ||
    item.relativePath in succeededPaths ||
    succeededDirPrefixes.any { prefix -> item.relativePath.startsWith(prefix) }

  private fun isRemovedByMove(
    relativePath: String,
    movedPaths: Set<String>,
    movedDirPrefixes: Set<String>,
  ): Boolean = relativePath in movedPaths || movedDirPrefixes.any { prefix -> relativePath.startsWith(prefix) }

  private fun buildBreadcrumbs(rootCanonical: File, currentCanonical: File): List<BreadcrumbSegment> {
    val segments = mutableListOf(BreadcrumbSegment(label = "Internal storage", directory = rootCanonical))
    if (currentCanonical == rootCanonical) return segments
    val relative = currentCanonical.relativeTo(rootCanonical).invariantSeparatorsPath
    var acc = rootCanonical
    for (part in relative.split('/').filter { it.isNotBlank() }) {
      acc = File(acc, part)
      segments.add(BreadcrumbSegment(label = part, directory = acc))
    }
    return segments
  }

  private data class TrashBatchOutcome(
    val trashedDocs: List<TrashedDocument>,
    val failedIds: Set<DocumentId>,
    val resolvedInsightIds: List<InsightId> = emptyList(),
  )

  private data class FolderPickerOutcome(
    val succeededCount: Int,
    val movedPaths: Set<String>,
    val movedDirPrefixes: Set<String>,
  )

  private data class DirectoryWatchTarget(val directory: File, val generation: Long)

  private object IdleDocumentIndexer : DocumentIndexer {
    override val progress: StateFlow<IndexProgress> = MutableStateFlow(IndexProgress.Idle)

    override suspend fun sync(
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      syncMode: IndexSyncMode,
      ocrEnabled: Boolean,
      preferencesProvider: (suspend () -> UserPreferences)?,
      clockMillis: (() -> Long)?,
      onProgress: (IndexProgress) -> Unit,
    ): IndexProgress.Completed = IndexProgress.Completed(indexedCount = 0, skippedCount = 0, removedCount = 0)

    override suspend fun wipeIndex() = Unit
  }

  private companion object {
    const val LOG_TAG = "FilesViewModel"
    const val DEFAULT_LIVE_DIRECTORY_REFRESH_DELAY_MILLIS = 200L
    const val DEFAULT_LIVE_SCAN_REFRESH_DELAY_MILLIS = 500L
    const val DEFAULT_LIVE_SUBSCRIPTION_STOP_TIMEOUT_MILLIS = 5_000L
    val NoOpIndexSyncTrigger = object : IndexSyncTrigger {
      override fun requestImmediateSync() = Unit
    }
    val NoOpStorageChangeObserver = object : StorageChangeObserver {
      override fun observeDirectoryChanges(directory: File) = emptyFlow<Unit>()
      override fun observeExternalStorageChanges() = emptyFlow<Unit>()
    }
  }
}
