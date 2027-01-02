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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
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
  private val directoryGen = AtomicLong(0L)
  private val scanGen = AtomicLong(0L)
  private val activeScanGen = AtomicLong(0L)
  private val trashGen = AtomicLong(0L)
  private val storageRoot: File
    get() = storageRootProvider.externalStorageRoot

  private val internalState = MutableStateFlow(
    FilesInternalState(
      user = FilesUserState(),
      data = FilesDataState(
        directory = RawDirectoryState(directory = storageRoot),
        nowEpochMillis = clockMillis(),
      ),
    ),
  )
  private val _uiState = MutableStateFlow(deriveUiState(internalState.value))
  val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()

  private val directoryRequests = MutableStateFlow<DirectoryLoadCommand?>(null)
  private val completedDirectoryGen = MutableStateFlow(0L)
  private val scanRequests = MutableStateFlow<ScanLoadCommand?>(null)
  private val completedScanGen = MutableStateFlow(0L)
  private val trashRequests = MutableStateFlow<TrashLoadCommand?>(null)
  private val completedTrashGen = MutableStateFlow(0L)
  private val folderPickerRequests = MutableStateFlow<FolderPickerCommand?>(null)

  private val inFlightTrashMutations = AtomicInteger(0)
  private val trashMutationEpoch = AtomicLong(0L)
  private val isEmptyingTrash = AtomicBoolean(false)
  private var lastIndexProgress: IndexProgress = IndexProgress.Idle

  private val liveObserver = FilesLiveObserver(
    storageRootProvider = storageRootProvider,
    storageChangeObserver = storageChangeObserver,
    liveDirectoryRefreshDelayMillis = liveDirectoryRefreshDelayMillis,
    liveScanRefreshDelayMillis = liveScanRefreshDelayMillis,
    liveSubscriptionStopTimeoutMillis = liveSubscriptionStopTimeoutMillis,
    activeLens = { internalState.value.user.activeLens },
    directoryState = { internalState.value.data.directory },
    pickerDirectory = { internalState.value.user.folderPicker?.currentDirectory },
    onRefresh = ::refresh,
    onReloadActiveSurface = ::reloadActiveSurfaceForLiveChange,
    onReloadScannedBuckets = { awaitScanLoad(loadScannedBuckets(forceRefresh = true)) },
  )
  private val dossierController = FilesDossierController(
    dossierRepository = dossierRepository,
    uiState = uiState,
    updateUserState = ::updateUserState,
    viewModelScope = viewModelScope,
    appScope = appScope,
    showMessage = ::showMessage,
    onTrashItems = { eligible -> trashItemsInternal(eligible, clearSelection = true) },
  )

  init {
    // Subscribe uiState sync, projector, and structured loaders before any initial updates fire.
    startUiStateSync()
    startProjectionLoop()
    startDirectoryLoaderLoop()
    startScanLoaderLoop()
    startTrashLoaderLoop()
    startFolderPickerLoaderLoop()
    observeSemanticMetadata()
    liveObserver.start(viewModelScope, _uiState.subscriptionCount)
    loadCurrentDirectory()
    loadScannedBuckets(forceRefresh = false)
    loadTrash()
  }

  private fun updateUserState(transform: (FilesUserState) -> FilesUserState) {
    internalState.update { current ->
      val nextUser = transform(current.user)
      if (nextUser === current.user) current else current.copy(user = nextUser)
    }
  }

  private fun updateDataState(transform: (FilesDataState) -> FilesDataState) {
    internalState.update { current ->
      val nextData = transform(current.data)
      if (nextData === current.data) current else current.copy(data = nextData)
    }
  }

  private fun startUiStateSync() {
    viewModelScope.launch {
      internalState.collect { internal ->
        val prev = _uiState.value
        val derived = deriveUiState(internal)
        val dayChanged = derived.nowEpochMillis != prev.nowEpochMillis &&
          localDateOf(derived.nowEpochMillis) != localDateOf(prev.nowEpochMillis)
        if (derived != prev && (dayChanged || derived.copy(nowEpochMillis = prev.nowEpochMillis) != prev)) {
          _uiState.value = derived
        }
      }
    }
  }

  private fun localDateOf(epochMillis: Long) =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()

  private fun startProjectionLoop() {
    viewModelScope.launch {
      var cache = FilesProjectionCache.EMPTY
      internalState
        .map { internal ->
          ProjectionTrigger(
            directory = internal.data.directory,
            scanned = internal.data.scanned,
            semantic = internal.data.semantic,
            mutations = internal.data.mutations,
            sortOrder = internal.user.sortOrder,
            selectedType = internal.user.selectedType,
            nowEpochMillis = internal.data.nowEpochMillis,
          )
        }
        .distinctUntilChanged()
        .collectLatest { trigger ->
          val sourceState = FilesSourceState(
            directory = trigger.directory,
            scanned = trigger.scanned,
            semantic = trigger.semantic,
            mutations = trigger.mutations,
            sortOrder = trigger.sortOrder,
            selectedType = trigger.selectedType,
            nowEpochMillis = trigger.nowEpochMillis,
          )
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

  private fun startDirectoryLoaderLoop() {
    viewModelScope.launch {
      directoryRequests.collectLatest { command ->
        when (command) {
          null -> Unit
          is DirectoryLoadCommand.Cancel -> markDirectoryGenDone(command.gen)
          is DirectoryLoadCommand.Load -> {
            try {
              executeDirectoryLoad(command.targetDirectory, command.updateNavigationState)
            } finally {
              markDirectoryGenDone(command.gen)
            }
          }
        }
      }
    }
  }

  private fun startScanLoaderLoop() {
    viewModelScope.launch {
      scanRequests.collectLatest { command ->
        when (command) {
          null -> Unit
          is ScanLoadCommand.Cancel -> markScanGenDone(command.gen)
          is ScanLoadCommand.Load -> {
            try {
              executeScanLoad(command.forceRefresh)
            } finally {
              if (scanRequests.value == command) {
                updateDataState { data ->
                  if (!data.scanned.isScanInFlight) {
                    data
                  } else {
                    data.copy(scanned = data.scanned.copy(isScanInFlight = false))
                  }
                }
              }
              markScanGenDone(command.gen)
            }
          }
        }
      }
    }
  }

  private fun startTrashLoaderLoop() {
    viewModelScope.launch {
      trashRequests.collectLatest { command ->
        when (command) {
          null -> Unit
          is TrashLoadCommand.Cancel -> markTrashGenDone(command.gen)
          is TrashLoadCommand.Load -> {
            try {
              executeTrashLoad()
            } finally {
              markTrashGenDone(command.gen)
            }
          }
        }
      }
    }
  }

  private fun startFolderPickerLoaderLoop() {
    viewModelScope.launch {
      folderPickerRequests.collectLatest { command ->
        when (command) {
          null,
          FolderPickerCommand.Cancel,
          -> Unit
          is FolderPickerCommand.Open -> {
            val startDir = withContext(ioDispatcher) {
              command.items.first().file.parentFile?.takeIf { it.isDirectory } ?: storageRoot
            }
            loadFolderPickerDirectory(items = command.items, mode = command.mode, directory = startDir)
          }
          is FolderPickerCommand.Navigate -> {
            loadFolderPickerDirectory(items = command.items, mode = command.mode, directory = command.directory)
          }
          is FolderPickerCommand.Refresh -> {
            refreshActiveFolderPicker(command.activePicker)
          }
        }
      }
    }
  }

  private fun commitProjection(projection: FilesProjectionResult) {
    internalState.update { current ->
      val nextUser = reconcileUserState(
        user = current.user,
        data = current.data,
        prevProjection = current.projection,
        projection = projection,
      )
      current.copy(
        user = nextUser,
        projection = projection,
      )
    }
  }

  private fun deriveUiState(internal: FilesInternalState): FilesUiState {
    val user = internal.user
    val data = internal.data
    val projection = internal.projection
    val selectedType = user.selectedType
    val typeMatches = projection != null && projection.selectedType == selectedType
    val baseFolders = projection?.folders.orEmpty()
    val baseFiles = projection?.files.orEmpty()
    val baseDossiers = projection?.dossiers.orEmpty()
    val baseTypeFiles = when {
      selectedType == null -> emptyList()
      typeMatches -> projection.typeFiles
      else -> emptyList()
    }
    val isLoadingTypeFiles = when {
      selectedType == null -> false
      typeMatches -> projection.isLoadingTypeFiles
      else -> true
    }

    val needsMutationOverlay = projection != null &&
      projection.appliedMutations !== data.mutations &&
      (
        data.mutations.pendingTrashOps.isNotEmpty() ||
          data.mutations.diskTrashed.isNotEmpty() ||
          data.mutations.purgedDocIds.isNotEmpty() ||
          data.mutations.purgedDirPrefixes.isNotEmpty()
        )

    val folders: List<FileEntryItem>
    val files: List<FileEntryItem>
    val typeFiles: List<FileEntryItem>
    val dossiers: List<DossierCardUiModel>
    val activeDossierId: String?
    val activeDossierFilter: DossierFilter
    if (!needsMutationOverlay) {
      folders = baseFolders
      files = baseFiles
      typeFiles = baseTypeFiles
      dossiers = baseDossiers
      activeDossierId = user.activeDossierId
      activeDossierFilter = user.activeDossierFilter
    } else {
      val overlaid = applyMutationOverlay(
        mutations = data.mutations,
        baseFolders = baseFolders,
        baseFiles = baseFiles,
        baseTypeFiles = baseTypeFiles,
        baseDossiers = baseDossiers,
        activeDossierId = user.activeDossierId,
        activeDossierFilter = user.activeDossierFilter,
      )
      folders = overlaid.folders
      files = overlaid.files
      typeFiles = overlaid.typeFiles
      dossiers = overlaid.dossiers
      activeDossierId = overlaid.activeDossierId
      activeDossierFilter = overlaid.activeDossierFilter
    }

    val nextActionSheetItem = if (projection != null) {
      user.actionSheetItem?.withFolderSize(projection.folderSizes, projection.hasLoadedFromDisk)
    } else {
      user.actionSheetItem
    }
    val nextDetailsTarget = if (projection != null) {
      user.detailsTarget?.withFolderSize(projection.folderSizes, projection.hasLoadedFromDisk)
    } else {
      user.detailsTarget
    }

    return FilesUiState(
      activeLens = user.activeLens,
      viewMode = user.viewMode,
      sortOrder = user.sortOrder,
      currentDirectory = projection?.directory ?: data.directory.directory,
      isAtStorageRoot = projection?.isAtStorageRoot ?: data.directory.isAtStorageRoot,
      breadcrumbs = projection?.breadcrumbs ?: data.directory.breadcrumbs,
      storageSummary = projection?.storageSummary ?: data.directory.storageSummary,
      folders = folders,
      files = files,
      typeSummaries = projection?.typeSummaries.orEmpty(),
      selectedType = selectedType,
      typeFiles = typeFiles,
      isLoadingTypeFiles = isLoadingTypeFiles,
      trashedItems = projection?.trashedItems.orEmpty(),
      totalTrashBytes = projection?.totalTrashBytes ?: 0L,
      dossiers = dossiers,
      activeDossierId = activeDossierId,
      activeDossierFilter = activeDossierFilter,
      selectedPaths = user.selectedPaths,
      isLoading = projection?.let { !it.isDirectoryLoaded } ?: !data.directory.isLoaded,
      indexProgress = data.indexProgress,
      actionSheetItem = nextActionSheetItem,
      activeInsightSheet = user.activeInsightSheet,
      imageViewer = user.imageViewer,
      renameTarget = user.renameTarget,
      detailsTarget = nextDetailsTarget,
      addToDossierTarget = user.addToDossierTarget,
      renameDossierTarget = user.renameDossierTarget,
      mergeDossiers = user.mergeDossiers,
      deleteDossierTarget = user.deleteDossierTarget,
      folderPicker = user.folderPicker,
      showEmptyTrashDialog = user.showEmptyTrashDialog,
      snackbarEvent = user.snackbarEvent,
      nowEpochMillis = projection?.nowEpochMillis ?: data.nowEpochMillis,
    )
  }

  private fun applyMutationOverlay(
    mutations: MutationOverlayState,
    baseFolders: List<FileEntryItem>,
    baseFiles: List<FileEntryItem>,
    baseTypeFiles: List<FileEntryItem>,
    baseDossiers: List<DossierCardUiModel>,
    activeDossierId: String?,
    activeDossierFilter: DossierFilter,
  ): PendingTrashOverlayResult {
    val isHidden = mutations.hiddenDocumentFilter()
    val pendingPaths = if (mutations.pendingTrashOps.isEmpty()) {
      emptySet()
    } else {
      mutations.pendingTrashOps.values.flatMapTo(HashSet()) { it.targetPaths }
    }
    fun shouldHide(item: FileEntryItem): Boolean =
      (item.documentId != null && isHidden(item.documentId)) || item.relativePath in pendingPaths

    val nextFolders = baseFolders.filterNot(::shouldHide)
    val nextFiles = baseFiles.filterNot(::shouldHide)
    val nextTypeFiles = baseTypeFiles.filterNot(::shouldHide)
    val nextDossiers = baseDossiers.mapNotNull { dossier ->
      val remaining = dossier.files.filterNot(::shouldHide)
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
    val hadActiveDossier = activeDossierId != null && baseDossiers.any { it.id == activeDossierId }
    val nextActiveDossier = activeDossierId?.let { id -> nextDossiers.firstOrNull { it.id == id } }
    val nextActiveDossierId = if (hadActiveDossier && nextActiveDossier == null) null else activeDossierId
    return PendingTrashOverlayResult(
      folders = nextFolders,
      files = nextFiles,
      typeFiles = nextTypeFiles,
      dossiers = nextDossiers,
      activeDossierId = nextActiveDossierId,
      activeDossierFilter = normalizeDossierFilter(activeDossierFilter, nextActiveDossier),
    )
  }

  private fun reconcileUserState(
    user: FilesUserState,
    data: FilesDataState,
    prevProjection: FilesProjectionResult?,
    projection: FilesProjectionResult,
  ): FilesUserState {
    val hadActiveDossier = user.activeDossierId != null &&
      prevProjection?.dossiers?.any { it.id == user.activeDossierId } == true
    val activeDossier = user.activeDossierId?.let { id ->
      projection.dossiers.firstOrNull { it.id == id }
    }
    val nextActiveDossierId = if (hadActiveDossier && activeDossier == null) null else user.activeDossierId
    val nextActiveDossierFilter = normalizeDossierFilter(user.activeDossierFilter, activeDossier)
    val nextMergeDossiers = user.mergeDossiers?.let { merge ->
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
    val nextDeleteDossierTarget = user.deleteDossierTarget?.let { target ->
      projection.dossiers.firstOrNull { it.id == target.id }
    }
    val zoneId = ZoneId.systemDefault()
    val projectionToday = Instant.ofEpochMilli(projection.nowEpochMillis).atZone(zoneId).toLocalDate()
    val nextActiveInsightSheet = user.activeInsightSheet?.let { sheet ->
      val isStillActive = data.semantic.insights.any {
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
    val nextImageViewer = when (val viewer = user.imageViewer) {
      is FilesImageViewerState.DuplicateSheet ->
        if (nextActiveInsightSheet is ActiveFileInsightSheet.Duplicate &&
          nextActiveInsightSheet.insightId == viewer.insightId
        ) {
          viewer
        } else {
          null
        }
      else -> user.imageViewer
    }
    val reconciled = user.copy(
      activeDossierId = nextActiveDossierId,
      activeDossierFilter = nextActiveDossierFilter,
      mergeDossiers = nextMergeDossiers,
      deleteDossierTarget = nextDeleteDossierTarget,
      activeInsightSheet = nextActiveInsightSheet,
      imageViewer = nextImageViewer,
    )
    val typeMatches = user.selectedType == projection.selectedType
    val candidateUi = deriveUiState(FilesInternalState(user = reconciled, data = data, projection = projection))
    val nextSelectedPaths = pruneSelectedPaths(
      candidate = candidateUi,
      projection = projection,
      typeMatches = typeMatches,
    )
    return if (nextSelectedPaths == reconciled.selectedPaths) {
      reconciled
    } else {
      reconciled.copy(selectedPaths = nextSelectedPaths)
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
          updateDataState { data ->
            data.copy(
              semantic = data.semantic.copy(insights = insights),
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
          updateDataState { data ->
            val retainedPurged = if (data.mutations.purgedDocIds.isEmpty()) {
              emptySet()
            } else {
              data.mutations.purgedDocIds.intersect(activeDossierDocIds)
            }
            val retainedPrefixes = if (data.mutations.purgedDirPrefixes.isEmpty()) {
              emptySet()
            } else {
              data.mutations.purgedDirPrefixes.filterTo(HashSet()) { prefix ->
                activeDossierDocIds.any { it.relativePath.startsWith(prefix) }
              }
            }
            data.copy(
              semantic = data.semantic.copy(dossiers = dossiers),
              mutations = data.mutations.copy(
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
        updateDataState { it.copy(indexProgress = progress) }
        if (finishedPass) {
          loadCurrentDirectory()
          loadScannedBuckets(forceRefresh = !fileStorage.hasFreshScanSnapshot)
        }
      }
    }
  }

  private suspend fun reloadActiveSurfaceForLiveChange() {
    when (internalState.value.user.activeLens) {
      FilesLens.FOLDERS -> awaitDirectoryLoad(loadCurrentDirectory())
      FilesLens.TRASH -> awaitTrashLoad(loadTrash())
      FilesLens.DOSSIERS,
      FilesLens.TYPES,
      -> Unit
    }
    val activePicker = internalState.value.user.folderPicker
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
    updateUserState { state ->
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
    liveObserver.syncWatchedFolderPickerDirectory(rearmIfInactive = true)
  }

  fun selectLens(lens: FilesLens) {
    logcat(LogPriority.DEBUG) { "Selected Files lens: $lens" }
    updateUserState {
      it.copy(
        activeLens = lens,
        selectedPaths = emptySet(),
        activeDossierId = if (lens == FilesLens.DOSSIERS) it.activeDossierId else null,
      )
    }
    liveObserver.syncWatchedDirectory()
    if (lens == FilesLens.TRASH) {
      loadTrash()
      return
    }
    val needsForcedScan = liveObserver.consumePendingScanRefresh()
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
    updateUserState { state ->
      val next = if (state.viewMode == FilesViewMode.LIST) FilesViewMode.GRID else FilesViewMode.LIST
      logcat(LogPriority.DEBUG) { "Toggled Files view mode: ${state.viewMode} -> $next" }
      state.copy(viewMode = next)
    }
  }

  fun setSortOrder(order: FilesSortOrder) {
    logcat(LogPriority.DEBUG) { "Updated Files sort order: $order" }
    updateUserState { it.copy(sortOrder = order) }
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
      updateUserState { it.copy(selectedType = null, selectedPaths = emptySet()) }
      return
    }
    if (bucket == internalState.value.user.selectedType) {
      updateUserState { it.copy(selectedPaths = emptySet()) }
      return
    }
    val now = clockMillis()
    internalState.update { current ->
      current.copy(
        user = current.user.copy(selectedType = bucket, selectedPaths = emptySet()),
        data = current.data.copy(nowEpochMillis = now),
      )
    }
  }

  fun startSelection(item: FileEntryItem) {
    logcat(LogPriority.DEBUG) { "Started multi-select mode: initial=${item.relativePath}" }
    updateUserState { it.copy(selectedPaths = setOf(item.relativePath)) }
  }

  fun toggleSelection(item: FileEntryItem) {
    updateUserState { state ->
      val updated = if (item.relativePath in state.selectedPaths) {
        state.selectedPaths - item.relativePath
      } else {
        state.selectedPaths + item.relativePath
      }
      state.copy(selectedPaths = updated)
    }
  }

  fun selectAllVisible() {
    val visible = _uiState.value.visibleSelectableItems.map { it.relativePath }.toSet()
    updateUserState { state ->
      val next = if (visible.isNotEmpty() && state.selectedPaths.containsAll(visible)) emptySet() else visible
      state.copy(selectedPaths = next)
    }
  }

  fun clearSelection() {
    if (internalState.value.user.selectedPaths.isNotEmpty()) {
      logcat(LogPriority.DEBUG) { "Cleared selection (${internalState.value.user.selectedPaths.size} items)" }
    }
    updateUserState { it.copy(selectedPaths = emptySet()) }
  }

  fun openDossier(dossierId: String) = dossierController.openDossier(dossierId)

  fun closeDossier() = dossierController.closeDossier()

  fun openDossierFromExternal(dossierId: String) {
    logcat(LogPriority.DEBUG) { "Opened dossier from external navigation: id=$dossierId" }
    updateUserState {
      it.copy(
        activeLens = FilesLens.DOSSIERS,
        activeDossierId = dossierId,
        activeDossierFilter = DossierFilter.All,
        selectedPaths = emptySet(),
      )
    }
    liveObserver.syncWatchedDirectory()
    val needsForcedScan = liveObserver.consumePendingScanRefresh()
    loadScannedBuckets(forceRefresh = needsForcedScan)
  }

  fun openDossiersLens() {
    logcat(LogPriority.DEBUG) { "Opened dossiers lens from external navigation" }
    updateUserState {
      it.copy(
        activeLens = FilesLens.DOSSIERS,
        activeDossierId = null,
        activeDossierFilter = DossierFilter.All,
        selectedPaths = emptySet(),
      )
    }
    liveObserver.syncWatchedDirectory()
    val needsForcedScan = liveObserver.consumePendingScanRefresh()
    loadScannedBuckets(forceRefresh = needsForcedScan)
  }

  fun selectDossierFilter(filter: DossierFilter) = dossierController.selectDossierFilter(filter)

  fun togglePinDossier(dossierId: String) = dossierController.togglePinDossier(dossierId)

  fun openRenameDossierDialog(dossier: DossierCardUiModel) = dossierController.openRenameDossierDialog(dossier)

  fun dismissRenameDossierDialog() = dossierController.dismissRenameDossierDialog()

  fun openDeleteDossierDialog(dossier: DossierCardUiModel) = dossierController.openDeleteDossierDialog(dossier)

  fun dismissDeleteDossierDialog() = dossierController.dismissDeleteDossierDialog()

  fun confirmDeleteDossier(dossierId: String) = dossierController.confirmDeleteDossier(dossierId)

  fun confirmRenameDossier(dossierId: String, newName: String) =
    dossierController.confirmRenameDossier(dossierId, newName)

  fun openMergeDossiersSheet(initialDossierId: String? = null) =
    dossierController.openMergeDossiersSheet(initialDossierId)

  fun toggleMergeDossierSelection(dossierId: String) = dossierController.toggleMergeDossierSelection(dossierId)

  fun updateMergeDossiersName(name: String) = dossierController.updateMergeDossiersName(name)

  fun dismissMergeDossiersSheet() = dossierController.dismissMergeDossiersSheet()

  fun confirmMergeDossiers() = dossierController.confirmMergeDossiers()

  fun openAddToDossierSheet(item: FileEntryItem) = dossierController.openAddToDossierSheet(item)

  fun dismissAddToDossierSheet() = dossierController.dismissAddToDossierSheet()

  fun addDocumentToExistingDossier(dossierId: String, item: FileEntryItem) =
    dossierController.addDocumentToExistingDossier(dossierId, item)

  fun createDossierWithDocument(name: String, item: FileEntryItem) =
    dossierController.createDossierWithDocument(name, item)

  fun removeDocumentFromActiveDossier(item: FileEntryItem) = dossierController.removeDocumentFromActiveDossier(item)

  fun refresh() {
    loadCurrentDirectory()
    loadScannedBuckets(forceRefresh = true)
    loadTrash()
    val activePicker = internalState.value.user.folderPicker
    if (activePicker != null) {
      folderPickerRequests.value = FolderPickerCommand.Refresh(activePicker)
    }
  }

  fun refreshCurrentDate() {
    val now = clockMillis()
    val newDay = localDateOf(now)
    updateDataState { data ->
      if (localDateOf(data.nowEpochMillis) == newDay) data else data.copy(nowEpochMillis = now)
    }
  }

  fun openActionSheet(item: FileEntryItem) {
    updateUserState { it.copy(actionSheetItem = item, selectedPaths = emptySet()) }
  }

  fun dismissActionSheet() {
    updateUserState { it.copy(actionSheetItem = null) }
  }

  fun resolveFile(documentId: DocumentId): File = fileStorage.resolveFile(documentId)

  fun openInsightSheet(item: FileEntryItem) {
    updateUserState { it.copy(actionSheetItem = null) }
    val badge = item.badge ?: return
    val currentData = internalState.value.data
    val insight = currentData.semantic.insights.firstOrNull {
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
        val isHidden = currentData.mutations.hiddenDocumentFilter()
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
    updateUserState { it.copy(activeInsightSheet = sheet) }
  }

  fun dismissInsightSheet() {
    updateUserState { it.withoutInsightSheet() }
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
        isSelected = null,
      )
    }
    updateUserState {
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
        updateUserState {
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
          isSelected = null,
        )
        updateUserState {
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
    updateUserState { it.copy(imageViewer = null) }
  }

  private fun FilesUserState.withoutInsightSheet(): FilesUserState = copy(
    activeInsightSheet = null,
    imageViewer = if (imageViewer is FilesImageViewerState.DuplicateSheet) null else imageViewer,
  )

  fun toggleDuplicateSheetMember(documentId: DocumentId) {
    updateUserState { state ->
      val sheet = state.activeInsightSheet as? ActiveFileInsightSheet.Duplicate ?: return@updateUserState state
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
    updateUserState { it.withoutInsightSheet() }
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
    updateUserState { it.withoutInsightSheet() }
    appScope.launch {
      insightRepository.updateStatus(insightId, InsightStatus.DONE)
      onResolveInsights(listOf(insightId))
      logcat(LOG_TAG, LogPriority.INFO) { "Marked deadline added to calendar from Files: id=${insightId.value}" }
    }
  }

  fun trashDuplicateSheetSelection(onResolveInsights: (Collection<InsightId>) -> Unit = {}) {
    val sheet = internalState.value.user.activeInsightSheet as? ActiveFileInsightSheet.Duplicate ?: return
    val selectedMembers = sheet.members.filter { it.isSelectedForTrash }
    if (selectedMembers.isEmpty()) return
    val allMemberIds = internalState.value.data.semantic.insights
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
    updateUserState { it.withoutInsightSheet() }
    trashItemsInternal(
      items = items,
      insightToResolve = sheet.insightId to allMemberIds,
      onResolveInsights = onResolveInsights,
    )
  }

  fun openRenameDialog(item: FileEntryItem) {
    updateUserState { it.copy(actionSheetItem = null, renameTarget = item) }
  }

  fun dismissRenameDialog() {
    updateUserState { it.copy(renameTarget = null) }
  }

  fun confirmRename(item: FileEntryItem, newName: String) {
    val trimmed = newName.trim()
    updateUserState { it.copy(renameTarget = null) }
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
          indexSyncTrigger.requestImmediateSync()
        } else {
          logcat(LogPriority.WARN) { "Rename failed: ${item.relativePath} -> $trimmed" }
        }
        result
      }.await()
      if (renamed != null) {
        showMessage("Renamed to ${renamed.name}")
        refresh()
      } else {
        showMessage("Could not rename ${item.name}")
      }
    }
  }

  fun openDetailsDialog(item: FileEntryItem) {
    updateUserState { it.copy(actionSheetItem = null, detailsTarget = item) }
  }

  fun dismissDetailsDialog() {
    updateUserState { it.copy(detailsTarget = null) }
  }

  fun openFolderPicker(item: FileEntryItem, mode: FolderPickerMode) {
    updateUserState { it.copy(actionSheetItem = null) }
    openFolderPickerFor(listOf(item), mode)
  }

  fun openBatchFolderPicker(mode: FolderPickerMode) {
    val items = _uiState.value.selectedItems
    if (items.isEmpty()) return
    openFolderPickerFor(items, mode)
  }

  private fun openFolderPickerFor(items: List<FileEntryItem>, mode: FolderPickerMode) {
    folderPickerRequests.value = FolderPickerCommand.Open(items = items, mode = mode)
  }

  fun navigateFolderPicker(directory: File) {
    val picker = internalState.value.user.folderPicker ?: return
    folderPickerRequests.value = FolderPickerCommand.Navigate(
      items = picker.sources,
      mode = picker.mode,
      directory = directory,
    )
  }

  fun navigateFolderPickerUp() {
    val picker = internalState.value.user.folderPicker ?: return
    val parent = picker.currentDirectory.parentFile ?: return
    navigateFolderPicker(parent)
  }

  fun dismissFolderPicker() {
    folderPickerRequests.value = FolderPickerCommand.Cancel
    updateUserState { it.copy(folderPicker = null) }
    liveObserver.syncWatchedFolderPickerDirectory()
  }

  fun confirmFolderPicker() {
    val picker = internalState.value.user.folderPicker ?: return
    if (!picker.canConfirmHere) return
    val currentDir = _uiState.value.currentDirectory
    val movingOutOfCurrentDir = picker.mode == FolderPickerMode.MOVE && picker.currentDirectory != currentDir
    val moveOpId = if (movingOutOfCurrentDir) {
      val opId = mutationOpIds.getAndIncrement()
      val movedPaths = picker.sources.mapTo(HashSet()) { it.relativePath }
      val movedDirPrefixes = picker.sources
        .filter { it.isDirectory }
        .mapTo(HashSet()) { "${it.relativePath}/" }
      cancelDirectoryLoad()
      cancelScanLoad()
      val pendingMove = PendingMoveOp(opId = opId, paths = movedPaths, dirPrefixes = movedDirPrefixes)
      updateDataState { data ->
        data.copy(
          mutations = data.mutations.copy(
            pendingMoveOps = data.mutations.pendingMoveOps + (opId to pendingMove),
          ),
        )
      }
      opId
    } else {
      null
    }
    folderPickerRequests.value = FolderPickerCommand.Cancel
    updateUserState { it.copy(folderPicker = null, selectedPaths = emptySet()) }
    liveObserver.syncWatchedFolderPickerDirectory()
    val targetLabel = picker.currentDirectory.name.ifBlank { "Internal storage" }
    viewModelScope.launch {
      val outcome = appScope.async {
        val result = executeFolderPickerOperation(picker, targetLabel)
        if (result.succeededCount > 0) {
          indexSyncTrigger.requestImmediateSync()
        }
        result
      }.await()
      if (moveOpId != null) {
        val commitNow = clockMillis()
        updateDataState { data ->
          val remainingMoves = data.mutations.pendingMoveOps - moveOpId
          if (outcome.movedPaths.isEmpty()) {
            data.copy(
              mutations = data.mutations.copy(pendingMoveOps = remainingMoves),
              nowEpochMillis = commitNow,
            )
          } else {
            val nextDocs = data.scanned.rawDocs.filterNot { doc ->
              isRemovedByMove(doc.id.relativePath, outcome.movedPaths, outcome.movedDirPrefixes)
            }
            val nextFolders = data.directory.rawFolders.filterNot { item ->
              isRemovedByMove(item.relativePath, outcome.movedPaths, outcome.movedDirPrefixes)
            }
            val nextFiles = data.directory.rawFiles.filterNot { item ->
              isRemovedByMove(item.relativePath, outcome.movedPaths, outcome.movedDirPrefixes)
            }
            data.copy(
              directory = data.directory.copy(rawFolders = nextFolders, rawFiles = nextFiles),
              scanned = data.scanned.copy(rawDocs = nextDocs),
              mutations = data.mutations.copy(pendingMoveOps = remainingMoves),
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
    updateUserState { it.copy(actionSheetItem = null) }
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
      updateUserState { it.copy(selectedPaths = emptySet()) }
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

    cancelDirectoryLoad()
    cancelScanLoad()
    beginTrashMutation()

    val previouslyHidden = internalState.value.data.mutations.hiddenDocumentFilter()
    val pendingOp = PendingTrashOp(
      opId = opId,
      targetIds = targetIds,
      targetPaths = targetPaths,
      dirPrefixes = dirPrefixes,
      optimisticEntries = optimisticEntries,
    )
    // Apply pending trash overlay and selection clear in one atomic state update so uiState emits once.
    internalState.update { current ->
      val nextSelectedPaths = if (clearSelection) emptySet() else current.user.selectedPaths - targetPaths
      current.copy(
        user = current.user.copy(selectedPaths = nextSelectedPaths),
        data = current.data.copy(
          mutations = current.data.mutations.copy(
            pendingTrashOps = current.data.mutations.pendingTrashOps + (opId to pendingOp),
          ),
          nowEpochMillis = now,
        ),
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
            if (trashedDocs.isNotEmpty()) {
              indexSyncTrigger.requestImmediateSync()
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

        updateDataState { data ->
          val remainingOps = data.mutations.pendingTrashOps - opId
          if (succeededIds.isEmpty()) {
            data.copy(
              mutations = data.mutations.copy(pendingTrashOps = remainingOps),
              nowEpochMillis = commitNow,
            )
          } else {
            val nextDocs = data.scanned.rawDocs.filterNot { doc ->
              doc.id in succeededIds ||
                succeededDirPrefixes.any { prefix -> doc.id.relativePath.startsWith(prefix) }
            }
            val nextFolders = data.directory.rawFolders.filterNot { item ->
              isRemovedByTrash(item, succeededIds, succeededPaths, succeededDirPrefixes)
            }
            val nextFiles = data.directory.rawFiles.filterNot { item ->
              isRemovedByTrash(item, succeededIds, succeededPaths, succeededDirPrefixes)
            }
            val nextDiskTrashed = result.trashedDocs + data.mutations.diskTrashed.filterNot { it.id in succeededIds }
            data.copy(
              directory = data.directory.copy(rawFolders = nextFolders, rawFiles = nextFiles),
              scanned = data.scanned.copy(rawDocs = nextDocs),
              mutations = data.mutations.copy(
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
        updateUserState { state ->
          state.copy(
            snackbarEvent = FilesSnackbarEvent.UndoTrash(
              id = snackbarIds.getAndIncrement(),
              trashedItems = trashedPairs,
              resolvedInsightIds = outcome.resolvedInsightIds,
            ),
          )
        }
        if (outcome.failedIds.isNotEmpty()) {
          refresh()
        } else {
          loadTrash()
          if (!internalState.value.data.scanned.hasLoadedFromDisk) {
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

    val hadInFlightScan = internalState.value.data.scanned.isScanInFlight
    cancelScanLoad()
    beginTrashMutation()
    updateDataState { data ->
      val nextPurgedIds = data.mutations.purgedDocIds.filterNotTo(HashSet()) { id ->
        id in targetIds || restoredDirPrefixes.any { prefix -> id.relativePath.startsWith(prefix) }
      }
      val nextPurgedPrefixes = data.mutations.purgedDirPrefixes - restoredDirPrefixes
      data.copy(
        mutations = data.mutations.copy(
          pendingRestoreOps = data.mutations.pendingRestoreOps + (opId to PendingRestoreOp(opId, targetIds)),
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
              indexSyncTrigger.requestImmediateSync()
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
        updateDataState { data ->
          val nextDiskTrashed = if (restoredIdSet.isEmpty()) {
            data.mutations.diskTrashed
          } else {
            data.mutations.diskTrashed.filterNot { it.id in restoredIdSet }
          }
          val nextDocs = if (restoredDocs.isEmpty()) {
            data.scanned.rawDocs
          } else {
            data.scanned.rawDocs.filterNot { it.id in restoredDocIds } + restoredDocs
          }
          data.copy(
            scanned = data.scanned.copy(rawDocs = nextDocs),
            mutations = data.mutations.copy(
              diskTrashed = nextDiskTrashed,
              pendingRestoreOps = data.mutations.pendingRestoreOps - opId,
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
      loadCurrentDirectory()
      loadTrash()
      if (hadInFlightScan || !internalState.value.data.scanned.hasLoadedFromDisk || needsDirectoryOrPartialRescan) {
        loadScannedBuckets(forceRefresh = needsDirectoryOrPartialRescan)
      }
    }
  }

  fun restoreTrashedDocument(item: TrashedEntryItem) {
    undoTrash(listOf(item.document.id to item.document.displayName))
  }

  fun requestEmptyTrash() {
    if (_uiState.value.trashedItems.isNotEmpty()) {
      updateUserState { it.copy(showEmptyTrashDialog = true) }
    }
  }

  fun dismissEmptyTrash() {
    updateUserState { it.copy(showEmptyTrashDialog = false) }
  }

  fun confirmEmptyTrash() {
    updateUserState { it.copy(showEmptyTrashDialog = false) }
    val currentMutations = internalState.value.data.mutations
    if (isEmptyingTrash.get() &&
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
    isEmptyingTrash.set(true)
    beginTrashMutation()
    updateDataState { data ->
      data.copy(
        mutations = data.mutations.copy(
          diskTrashed = emptyList(),
          purgedDocIds = data.mutations.purgedDocIds + purgedIds,
          purgedDirPrefixes = data.mutations.purgedDirPrefixes + purgedPrefixes,
        ),
        nowEpochMillis = now,
      )
    }
    viewModelScope.launch {
      val removedCount = try {
        appScope.async {
          withContext(ioDispatcher) {
            val count = fileStorage.emptyTrash()
            logcat(LogPriority.INFO) { "Empty Trash committed: purged=$count" }
            count
          }
        }.await()
      } finally {
        isEmptyingTrash.set(false)
        endTrashMutation()
      }
      showMessage(if (removedCount == 1) "Deleted 1 item" else "Deleted $removedCount items")
      loadTrash()
      loadCurrentDirectory()
    }
  }

  fun showMessage(text: String) {
    updateUserState { state ->
      state.copy(snackbarEvent = FilesSnackbarEvent.Message(id = snackbarIds.getAndIncrement(), text = text))
    }
  }

  fun consumeSnackbar(id: Long) {
    updateUserState { state ->
      if (state.snackbarEvent?.id == id) state.copy(snackbarEvent = null) else state
    }
  }

  private fun loadCurrentDirectory(): Long {
    val pending = (directoryRequests.value as? DirectoryLoadCommand.Load)
      ?.takeIf { it.gen > completedDirectoryGen.value }
    val targetDir = pending?.targetDirectory ?: internalState.value.data.directory.directory
    val preserveNavUpdate = pending?.updateNavigationState ?: false
    return loadDirectory(targetDirectory = targetDir, updateNavigationState = preserveNavUpdate)
  }

  private fun loadDirectory(
    targetDirectory: File,
    updateNavigationState: Boolean,
    clearSelectedType: Boolean = false,
  ): Long {
    if (clearSelectedType) {
      selectType(null)
    }
    val gen = directoryGen.incrementAndGet()
    directoryRequests.value = DirectoryLoadCommand.Load(
      gen = gen,
      targetDirectory = targetDirectory,
      updateNavigationState = updateNavigationState,
    )
    return gen
  }

  private fun cancelDirectoryLoad() {
    val gen = directoryGen.incrementAndGet()
    directoryRequests.value = DirectoryLoadCommand.Cancel(gen = gen)
  }

  private fun markDirectoryGenDone(gen: Long) {
    completedDirectoryGen.update { maxOf(it, gen) }
  }

  private suspend fun awaitDirectoryLoad(gen: Long) {
    completedDirectoryGen.first { it >= gen }
  }

  private suspend fun executeDirectoryLoad(
    targetDirectory: File,
    updateNavigationState: Boolean,
  ) {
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
    } ?: return
    val (dirState, now) = loaded
    logcat(LogPriority.DEBUG) {
      "Loaded directory: name=${dirState.directory.name}, folders=${dirState.rawFolders.size}, " +
        "files=${dirState.rawFiles.size}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    if (updateNavigationState) {
      updateUserState { state ->
        state.copy(
          activeLens = FilesLens.FOLDERS,
          activeDossierId = null,
          selectedPaths = emptySet(),
        )
      }
      if (liveObserver.consumePendingScanRefresh()) {
        loadScannedBuckets(forceRefresh = true)
      }
    }
    updateDataState { data ->
      if (dirState == data.directory) {
        if (now == data.nowEpochMillis) data else data.copy(nowEpochMillis = now)
      } else {
        data.copy(
          directory = dirState,
          nowEpochMillis = now,
        )
      }
    }
    liveObserver.syncWatchedDirectory(rearmIfInactive = true)
  }

  private fun loadScannedBuckets(forceRefresh: Boolean = false): Long {
    if (forceRefresh) {
      liveObserver.clearPendingScanRefresh()
    }
    val currentScanned = internalState.value.data.scanned
    if (!forceRefresh) {
      val alreadyAppliedFresh = currentScanned.hasLoadedFromDisk &&
        fileStorage.hasFreshScanSnapshot &&
        fileStorage.scannedDocumentsVersion == currentScanned.snapshotVersion
      if (alreadyAppliedFresh) {
        return completedScanGen.value
      }
      if (currentScanned.isScanInFlight && !fileStorage.hasFreshScanSnapshot) {
        return activeScanGen.get()
      }
    }
    val gen = scanGen.incrementAndGet()
    activeScanGen.set(gen)
    updateDataState { data ->
      data.copy(scanned = data.scanned.copy(isScanInFlight = true))
    }
    scanRequests.value = ScanLoadCommand.Load(gen = gen, forceRefresh = forceRefresh)
    return gen
  }

  private fun cancelScanLoad() {
    val gen = scanGen.incrementAndGet()
    updateDataState { data ->
      if (!data.scanned.isScanInFlight) {
        data
      } else {
        data.copy(scanned = data.scanned.copy(isScanInFlight = false))
      }
    }
    scanRequests.value = ScanLoadCommand.Cancel(gen = gen)
  }

  private fun markScanGenDone(gen: Long) {
    completedScanGen.update { maxOf(it, gen) }
  }

  private suspend fun awaitScanLoad(gen: Long) {
    completedScanGen.first { it >= gen }
  }

  private suspend fun executeScanLoad(forceRefresh: Boolean) = coroutineScope {
    var hydrationJob: Job? = null
    if (!internalState.value.data.scanned.hasLoadedFromDisk && !fileStorage.hasFreshScanSnapshot) {
      hydrationJob = launch {
        val hydrated = documentIndexer.getIndexedMetadata()
        if (hydrated.isNotEmpty()) {
          val now = clockMillis()
          updateDataState { data ->
            if (data.scanned.hasLoadedFromDisk) {
              data
            } else {
              data.copy(
                scanned = data.scanned.copy(rawDocs = hydrated),
                nowEpochMillis = now,
              )
            }
          }
        }
      }
    }
    try {
      val startMark = TimeSource.Monotonic.markNow()
      val rawDocs = fileStorage.getScannedDocuments(forceRefresh = forceRefresh)
      val snapshotVersion = fileStorage.scannedDocumentsVersion
      hydrationJob?.cancel()
      val diskIds = if (internalState.value.data.mutations.purgedDocIds.isNotEmpty()) {
        withContext(defaultDispatcher) { rawDocs.mapTo(HashSet()) { it.id } }
      } else {
        emptySet()
      }
      val now = clockMillis()
      updateDataState { data ->
        val nextPurged = if (diskIds.isEmpty()) {
          data.mutations.purgedDocIds
        } else {
          data.mutations.purgedDocIds - diskIds
        }
        val effectiveDocs = if (rawDocs == data.scanned.rawDocs) data.scanned.rawDocs else rawDocs
        data.copy(
          scanned = ScannedCorpusState(
            rawDocs = effectiveDocs,
            hasLoadedFromDisk = true,
            snapshotVersion = snapshotVersion,
            isScanInFlight = false,
          ),
          mutations = data.mutations.copy(purgedDocIds = nextPurged),
          nowEpochMillis = now,
        )
      }
      logcat(LogPriority.DEBUG) {
        "Loaded type buckets: docs=${rawDocs.size}, snapshotVersion=$snapshotVersion, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: java.io.IOException) {
      logcat(LogPriority.WARN) { "Type bucket scan failed (${e.javaClass.simpleName})" }
    } catch (e: SecurityException) {
      logcat(LogPriority.WARN) { "Type bucket scan denied (${e.javaClass.simpleName})" }
    } finally {
      hydrationJob?.cancel()
    }
  }

  private fun beginTrashMutation() {
    inFlightTrashMutations.incrementAndGet()
    trashMutationEpoch.incrementAndGet()
    cancelTrashLoad()
  }

  private fun endTrashMutation() {
    trashMutationEpoch.incrementAndGet()
    inFlightTrashMutations.decrementAndGet()
  }

  private fun loadTrash(): Long {
    val gen = trashGen.incrementAndGet()
    trashRequests.value = TrashLoadCommand.Load(gen = gen)
    return gen
  }

  private fun cancelTrashLoad() {
    val gen = trashGen.incrementAndGet()
    trashRequests.value = TrashLoadCommand.Cancel(gen = gen)
  }

  private fun markTrashGenDone(gen: Long) {
    completedTrashGen.update { maxOf(it, gen) }
  }

  private suspend fun awaitTrashLoad(gen: Long) {
    completedTrashGen.first { it >= gen }
  }

  private suspend fun executeTrashLoad() {
    if (inFlightTrashMutations.get() > 0) return
    val readEpoch = trashMutationEpoch.get()
    if (inFlightTrashMutations.get() > 0) return
    val startMark = TimeSource.Monotonic.markNow()
    val (rawTrashed, trashDirExists) = withContext(ioDispatcher) {
      fileStorage.listTrashedDocuments() to storageRootProvider.trashDirectory.isDirectory
    }
    if (inFlightTrashMutations.get() > 0 || trashMutationEpoch.get() != readEpoch) {
      return
    }
    val now = clockMillis()
    logcat(LogPriority.DEBUG) {
      "Loaded trash: items=${rawTrashed.size}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    updateDataState { data ->
      val effectiveTrashed = if (rawTrashed == data.mutations.diskTrashed) {
        data.mutations.diskTrashed
      } else {
        rawTrashed
      }
      data.copy(
        mutations = data.mutations.copy(diskTrashed = effectiveTrashed),
        nowEpochMillis = now,
      )
    }
    if (internalState.value.user.activeLens == FilesLens.TRASH && trashDirExists) {
      liveObserver.syncWatchedDirectory(rearmIfInactive = true)
    }
  }

  private suspend fun loadFolderPickerDirectory(
    items: List<FileEntryItem>,
    mode: FolderPickerMode,
    directory: File,
  ) {
    val state = buildFolderPickerState(items = items, mode = mode, directory = directory)
    updateUserState { it.copy(folderPicker = state) }
    liveObserver.syncWatchedFolderPickerDirectory()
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

internal data class FilesUserState(
  val activeLens: FilesLens = FilesLens.FOLDERS,
  val viewMode: FilesViewMode = FilesViewMode.GRID,
  val sortOrder: FilesSortOrder = FilesSortOrder.NEWEST,
  val selectedType: FileTypeCategory? = null,
  val selectedPaths: Set<String> = emptySet(),
  val activeDossierId: String? = null,
  val activeDossierFilter: DossierFilter = DossierFilter.All,
  val actionSheetItem: FileEntryItem? = null,
  val activeInsightSheet: ActiveFileInsightSheet? = null,
  val imageViewer: FilesImageViewerState? = null,
  val renameTarget: FileEntryItem? = null,
  val detailsTarget: FileEntryItem? = null,
  val addToDossierTarget: FileEntryItem? = null,
  val renameDossierTarget: DossierCardUiModel? = null,
  val mergeDossiers: MergeDossiersState? = null,
  val deleteDossierTarget: DossierCardUiModel? = null,
  val folderPicker: FolderPickerState? = null,
  val showEmptyTrashDialog: Boolean = false,
  val snackbarEvent: FilesSnackbarEvent? = null,
)

internal data class FilesDataState(
  val directory: RawDirectoryState,
  val scanned: ScannedCorpusState = ScannedCorpusState(),
  val semantic: SemanticSourceState = SemanticSourceState(),
  val mutations: MutationOverlayState = MutationOverlayState(),
  val indexProgress: IndexProgress = IndexProgress.Idle,
  val nowEpochMillis: Long,
)

internal data class FilesInternalState(
  val user: FilesUserState,
  val data: FilesDataState,
  val projection: FilesProjectionResult? = null,
)

private data class ProjectionTrigger(
  val directory: RawDirectoryState,
  val scanned: ScannedCorpusState,
  val semantic: SemanticSourceState,
  val mutations: MutationOverlayState,
  val sortOrder: FilesSortOrder,
  val selectedType: FileTypeCategory?,
  val nowEpochMillis: Long,
)

private data class PendingTrashOverlayResult(
  val folders: List<FileEntryItem>,
  val files: List<FileEntryItem>,
  val typeFiles: List<FileEntryItem>,
  val dossiers: List<DossierCardUiModel>,
  val activeDossierId: String?,
  val activeDossierFilter: DossierFilter,
)

private sealed interface DirectoryLoadCommand {
  data class Load(val gen: Long, val targetDirectory: File, val updateNavigationState: Boolean) : DirectoryLoadCommand
  data class Cancel(val gen: Long) : DirectoryLoadCommand
}

private sealed interface ScanLoadCommand {
  data class Load(val gen: Long, val forceRefresh: Boolean) : ScanLoadCommand
  data class Cancel(val gen: Long) : ScanLoadCommand
}

private sealed interface TrashLoadCommand {
  data class Load(val gen: Long) : TrashLoadCommand
  data class Cancel(val gen: Long) : TrashLoadCommand
}

private sealed interface FolderPickerCommand {
  data class Open(val items: List<FileEntryItem>, val mode: FolderPickerMode) : FolderPickerCommand
  data class Navigate(val items: List<FileEntryItem>, val mode: FolderPickerMode, val directory: File) :
    FolderPickerCommand
  data class Refresh(val activePicker: FolderPickerState) : FolderPickerCommand
  data object Cancel : FolderPickerCommand
}
