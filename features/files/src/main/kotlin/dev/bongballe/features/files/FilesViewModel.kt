package dev.bongballe.features.files

import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.files.DocumentTypeResolver
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.CleanupRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.model.UserPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
  private val cleanupRepository: CleanupRepository,
  private val ioDispatcher: CoroutineDispatcher,
  private val appScope: CoroutineScope,
  private val clockMillis: () -> Long,
  private val storageSummaryProvider: (File) -> StorageSummary?,
  private val indexSyncTrigger: IndexSyncTrigger = NoOpIndexSyncTrigger,
  private val documentIndexer: DocumentIndexer = IdleDocumentIndexer,
) : ViewModel() {

  @Inject
  constructor(
    fileStorage: FileStorageRepository,
    storageRootProvider: StorageRootProvider,
    insightRepository: InsightRepository,
    dossierRepository: DossierRepository,
    cleanupRepository: CleanupRepository,
    indexSyncTrigger: IndexSyncTrigger,
    documentIndexer: DocumentIndexer,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    fileStorage = fileStorage,
    storageRootProvider = storageRootProvider,
    insightRepository = insightRepository,
    dossierRepository = dossierRepository,
    cleanupRepository = cleanupRepository,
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
  )

  private val snackbarIds = AtomicLong(1L)
  private val storageRoot: File
    get() = storageRootProvider.externalStorageRoot

  private val _uiState = MutableStateFlow(
    FilesUiState(currentDirectory = storageRoot, nowEpochMillis = clockMillis()),
  )
  val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()

  private var observedInsights: List<Insight> = emptyList()
  private var observedDossiers: List<Dossier> = emptyList()
  private var badgesByDocumentId: Map<DocumentId, FileBadge> = emptyMap()
  private var dossierNamesByDocumentId: Map<DocumentId, String> = emptyMap()
  private var cachedScannedDocs: List<DocumentMetadata> = emptyList()
  private var folderSizesByRelativePath: Map<String, Long> = emptyMap()
  private var hasLoadedScannedDocs = false
  private var lastIndexProgress: IndexProgress = IndexProgress.Idle
  private var currentDirectoryJob: Job? = null
  private var scannedBucketsJob: Job? = null
  private var trashJob: Job? = null
  private var reclaimableJob: Job? = null
  private val inFlightTrashIds = LinkedHashSet<DocumentId>()
  private val inFlightRestoreIds = LinkedHashSet<DocumentId>()
  private val purgedDocIds = LinkedHashSet<DocumentId>()

  init {
    observeSemanticMetadata()
    refresh()
  }

  private fun observeSemanticMetadata() {
    viewModelScope.launch {
      insightRepository.observeInsights()
        .catch { e ->
          logcat(LogPriority.WARN) { "Insights stream failed in FilesViewModel: ${e.asLog()}" }
        }
        .collect { insights ->
          observedInsights = insights
          badgesByDocumentId = buildBadgesMap(insights, clockMillis())
          reapplyDecorations()
          loadReclaimableBytes()
        }
    }
    viewModelScope.launch {
      dossierRepository.observeDossiers()
        .catch { e ->
          logcat(LogPriority.WARN) { "Dossiers stream failed in FilesViewModel: ${e.asLog()}" }
        }
        .collect { dossiers ->
          observedDossiers = dossiers
          val activeDossierDocIds = dossiers.flatMap { it.documentIds }.toSet()
          purgedDocIds.retainAll(activeDossierDocIds)
          dossierNamesByDocumentId = buildDossierNameMap(dossiers)
          reapplyDecorations()
        }
    }
    viewModelScope.launch {
      documentIndexer.progress.collect { progress ->
        val finishedPass = progress is IndexProgress.Completed && progress != lastIndexProgress
        lastIndexProgress = progress
        _uiState.update { it.copy(indexProgress = progress) }
        if (finishedPass) {
          loadScannedBuckets()
          loadReclaimableBytes()
        }
      }
    }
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
    when (lens) {
      FilesLens.FOLDERS -> loadCurrentDirectory()
      FilesLens.DOSSIERS -> loadReclaimableAndScanned()
      FilesLens.TYPES -> loadScannedBuckets()
      FilesLens.TRASH -> loadTrash()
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
    _uiState.update { state ->
      state.copy(
        sortOrder = order,
        folders = sortEntries(state.folders, order),
        files = sortEntries(state.files, order),
        typeFiles = sortEntries(state.typeFiles, order),
      )
    }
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
        _uiState.update { it.copy(selectedType = null, typeFiles = emptyList(), selectedPaths = emptySet()) }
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
    _uiState.update { it.copy(selectedType = bucket, selectedPaths = emptySet()) }
    if (bucket != null) {
      val now = clockMillis()
      val filtered = filterDocsByCategory(cachedScannedDocs, bucket).map { it.toFileEntryItem() }
      _uiState.update { state ->
        state.copy(typeFiles = sortEntries(filtered, state.sortOrder), nowEpochMillis = now)
      }
    } else {
      _uiState.update { it.copy(typeFiles = emptyList()) }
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

  fun confirmRenameDossier(dossierId: String, newName: String) {
    val trimmed = newName.trim()
    _uiState.update { it.copy(renameDossierTarget = null) }
    if (trimmed.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Rejected blank dossier rename for id=$dossierId" }
      showMessage("Dossier name cannot be empty")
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
      showMessage("Only files inside storage can be added to dossiers")
      return
    }
    val dossierName = _uiState.value.dossiers.firstOrNull { it.id == dossierId }?.name ?: "dossier"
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
      showMessage("Enter a valid dossier name")
      return
    }
    viewModelScope.launch {
      appScope.async {
        val created = dossierRepository.createDossier(trimmed, listOf(docId))
        logcat(LogPriority.INFO) { "Dossier create committed: id=${created.id}, path=${docId.relativePath}" }
        created
      }.await()
      showMessage("Created dossier $trimmed")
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
    loadScannedBuckets()
    loadTrash()
    loadReclaimableBytes()
  }

  fun openActionSheet(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = item, selectedPaths = emptySet()) }
  }

  fun dismissActionSheet() {
    _uiState.update { it.copy(actionSheetItem = null) }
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
    viewModelScope.launch {
      val startDir = withContext(ioDispatcher) {
        items.first().file.parentFile?.takeIf { it.isDirectory } ?: storageRoot
      }
      loadFolderPickerDirectory(items = items, mode = mode, directory = startDir)
    }
  }

  fun navigateFolderPicker(directory: File) {
    val picker = _uiState.value.folderPicker ?: return
    viewModelScope.launch {
      loadFolderPickerDirectory(items = picker.sources, mode = picker.mode, directory = directory)
    }
  }

  fun navigateFolderPickerUp() {
    val picker = _uiState.value.folderPicker ?: return
    val parent = picker.currentDirectory.parentFile ?: return
    navigateFolderPicker(parent)
  }

  fun dismissFolderPicker() {
    _uiState.update { it.copy(folderPicker = null) }
  }

  fun confirmFolderPicker() {
    val picker = _uiState.value.folderPicker ?: return
    if (!picker.canConfirmHere) return
    val currentDir = _uiState.value.currentDirectory
    val movingOutOfCurrentDir = picker.mode == FolderPickerMode.MOVE && picker.currentDirectory != currentDir
    if (movingOutOfCurrentDir) {
      val movedPaths = picker.sources.map { it.relativePath }.toSet()
      currentDirectoryJob?.cancel()
      scannedBucketsJob?.cancel()
      _uiState.update { state ->
        state.copy(
          folderPicker = null,
          selectedPaths = emptySet(),
          folders = state.folders.filterNot { it.relativePath in movedPaths },
          files = state.files.filterNot { it.relativePath in movedPaths },
          typeFiles = state.typeFiles.filterNot { it.relativePath in movedPaths },
        )
      }
    } else {
      _uiState.update { it.copy(folderPicker = null, selectedPaths = emptySet()) }
    }
    val targetLabel = picker.currentDirectory.name.ifBlank { "Internal storage" }
    viewModelScope.launch {
      val succeeded = appScope.async {
        var count = 0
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
        count
      }.await()
      val verb = if (picker.mode == FolderPickerMode.MOVE) "Moved" else "Copied"
      val message = when {
        succeeded == 0 -> "Could not ${verb.lowercase()} selected items"
        picker.sources.size == 1 -> "$verb ${picker.sources.first().name} to $targetLabel"
        else -> "$verb $succeeded items to $targetLabel"
      }
      showMessage(message)
      if (succeeded > 0) {
        indexSyncTrigger.requestImmediateSync()
      }
      refresh()
    }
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
    _uiState.update { it.copy(selectedPaths = emptySet()) }
    if (itemsToTrash.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Ignored batch trash with zero eligible items" }
      showMessage("Only items inside storage can be moved to Trash")
      return
    }
    trashItemsInternal(itemsToTrash)
  }

  private fun trashItemsInternal(items: List<FileEntryItem>) {
    val eligible = items.filter { it.documentId != null }
    if (eligible.isEmpty()) return
    val now = clockMillis()
    val targetIds = eligible.mapNotNull { it.documentId }.toSet()
    val targetPaths = eligible.map { it.relativePath }.toSet()
    val trashedDirPrefixes = eligible.filter { it.isDirectory }.map { "${it.relativePath}/" }
    val affectedDocIds = buildSet {
      addAll(targetIds)
      if (trashedDirPrefixes.isNotEmpty()) {
        for (doc in cachedScannedDocs) {
          if (trashedDirPrefixes.any { prefix -> doc.id.relativePath.startsWith(prefix) }) {
            add(doc.id)
          }
        }
        for (dossier in observedDossiers) {
          for (docId in dossier.documentIds) {
            if (trashedDirPrefixes.any { prefix -> docId.relativePath.startsWith(prefix) }) {
              add(docId)
            }
          }
        }
      }
    }

    currentDirectoryJob?.cancel()
    scannedBucketsJob?.cancel()
    trashJob?.cancel()
    inFlightTrashIds.addAll(affectedDocIds)
    setScannedDocs(cachedScannedDocs.filterNot { it.id in affectedDocIds })

    val optimisticTrashed = eligible.map { item ->
      val docId = checkNotNull(item.documentId)
      TrashedEntryItem(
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
    val updatedTypeSummaries = buildTypeSummaries(cachedScannedDocs)
    val updatedDossiers = buildDossierModels(now, extraHiddenIds = affectedDocIds)
    _uiState.update { state ->
      val nextTrashed = optimisticTrashed + state.trashedItems.filterNot { it.document.id in targetIds }
      val nextActiveDossier = state.activeDossierId?.let { id -> updatedDossiers.firstOrNull { it.id == id } }
      val nextActiveDossierId = nextActiveDossier?.id
      val nextFolders = state.folders
        .filterNot { it.relativePath in targetPaths }
        .map { it.withFolderSize() }
      state.copy(
        folders = sortEntries(nextFolders, state.sortOrder),
        files = state.files.filterNot { it.relativePath in targetPaths },
        typeFiles = state.typeFiles.filterNot { entry ->
          entry.relativePath in targetPaths ||
            trashedDirPrefixes.any { prefix -> entry.relativePath.startsWith(prefix) }
        },
        typeSummaries = updatedTypeSummaries,
        dossiers = updatedDossiers,
        activeDossierId = nextActiveDossierId,
        activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, nextActiveDossier),
        selectedPaths = state.selectedPaths - targetPaths,
        trashedItems = nextTrashed,
        totalTrashBytes = nextTrashed.sumOf { it.document.sizeBytes },
        nowEpochMillis = now,
      )
    }

    viewModelScope.launch {
      val outcome = appScope.async {
        val pairs = mutableListOf<Pair<DocumentId, String>>()
        val failedIds = mutableListOf<DocumentId>()
        for (item in eligible) {
          val docId = item.documentId ?: continue
          try {
            val trashed = fileStorage.trashDocument(docId, now)
            pairs.add(trashed.id to trashed.displayName)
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
        logcat(LogPriority.INFO) {
          "Batch trash committed: requested=${eligible.size}, trashed=${pairs.size}, failed=${failedIds.size}"
        }
        TrashBatchOutcome(trashedPairs = pairs, failedIds = failedIds.toSet())
      }.await()

      inFlightTrashIds.removeAll(affectedDocIds)
      if (outcome.failedIds.isNotEmpty()) {
        _uiState.update { state ->
          val remaining = state.trashedItems.filterNot { it.document.id in outcome.failedIds }
          state.copy(
            trashedItems = remaining,
            totalTrashBytes = remaining.sumOf { it.document.sizeBytes },
          )
        }
      }
      if (outcome.trashedPairs.isNotEmpty()) {
        _uiState.update { state ->
          state.copy(
            snackbarEvent = FilesSnackbarEvent.UndoTrash(
              id = snackbarIds.getAndIncrement(),
              trashedItems = outcome.trashedPairs,
            ),
          )
        }
        indexSyncTrigger.requestImmediateSync()
        if (outcome.failedIds.isNotEmpty()) {
          refresh()
        } else {
          loadTrash()
          loadReclaimableBytes()
          if (!hasLoadedScannedDocs) {
            loadScannedBuckets()
          }
        }
      } else {
        showMessage("Could not move items to Trash")
        refresh()
      }
    }
  }

  fun undoTrash(items: List<Pair<DocumentId, String>>) {
    if (items.isEmpty()) return
    val targetIds = items.map { it.first }.toSet()
    val restoredDirPrefixes = _uiState.value.trashedItems
      .filter { it.document.id in targetIds && it.document.isDirectory }
      .map { "${it.document.id.relativePath}/" }
    val now = clockMillis()
    trashJob?.cancel()
    inFlightRestoreIds.addAll(targetIds)
    purgedDocIds.removeAll { id ->
      id in targetIds || restoredDirPrefixes.any { prefix -> id.relativePath.startsWith(prefix) }
    }
    _uiState.update { state ->
      val remainingTrashed = state.trashedItems.filterNot { it.document.id in targetIds }
      val rebuiltDossiers = buildDossierModels(
        nowEpochMillis = now,
        trashedIds = remainingTrashed.map { it.document.id }.toSet(),
      )
      val activeDossier = state.activeDossierId?.let { id -> rebuiltDossiers.firstOrNull { it.id == id } }
      state.copy(
        trashedItems = remainingTrashed,
        totalTrashBytes = remainingTrashed.sumOf { it.document.sizeBytes },
        dossiers = rebuiltDossiers,
        activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, activeDossier),
        nowEpochMillis = now,
      )
    }

    viewModelScope.launch {
      val restoredIds = appScope.async {
        val restored = mutableListOf<DocumentId>()
        for ((docId, _) in items) {
          if (fileStorage.restoreDocument(docId)) {
            restored.add(docId)
          } else {
            logcat(LogPriority.WARN) { "Restore failed: path=${docId.relativePath}" }
          }
        }
        logcat(LogPriority.INFO) { "Batch restore committed: requested=${items.size}, restored=${restored.size}" }
        restored
      }.await()

      inFlightRestoreIds.removeAll(targetIds)
      var restoredDirectory = false
      if (restoredIds.isNotEmpty()) {
        val (restoredDocs, foundDirectory) = withContext(ioDispatcher) {
          val docs = mutableListOf<DocumentMetadata>()
          var sawDirectory = false
          for (docId in restoredIds) {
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
        restoredDirectory = foundDirectory
        if (restoredDocs.isNotEmpty()) {
          val restoredDocIds = restoredDocs.map { it.id }.toSet()
          setScannedDocs(cachedScannedDocs.filterNot { it.id in restoredDocIds } + restoredDocs)
          val updatedNow = clockMillis()
          val updatedTypeSummaries = buildTypeSummaries(cachedScannedDocs)
          _uiState.update { state ->
            val activeTypeFiles = state.selectedType?.let { selected ->
              sortEntries(
                filterDocsByCategory(cachedScannedDocs, selected).map { it.toFileEntryItem() },
                state.sortOrder,
              )
            }.orEmpty()
            val updatedDossiers = buildDossierModels(
              nowEpochMillis = updatedNow,
              trashedIds = state.trashedItems.map { it.document.id }.toSet(),
            )
            val activeDossier = state.activeDossierId?.let { id -> updatedDossiers.firstOrNull { it.id == id } }
            state.copy(
              folders = sortEntries(state.folders.map { it.withFolderSize() }, state.sortOrder),
              typeSummaries = updatedTypeSummaries,
              typeFiles = activeTypeFiles,
              dossiers = updatedDossiers,
              activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, activeDossier),
              nowEpochMillis = updatedNow,
            )
          }
        }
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
      loadReclaimableBytes()
      if (!hasLoadedScannedDocs || restoredDirectory || restoredIds.size < items.size) {
        loadScannedBuckets()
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
    val purgedIds = _uiState.value.trashedItems.map { it.document.id }.toSet()
    trashJob?.cancel()
    purgedDocIds.addAll(purgedIds)
    _uiState.update {
      it.copy(
        showEmptyTrashDialog = false,
        trashedItems = emptyList(),
        totalTrashBytes = 0L,
      )
    }
    val now = clockMillis()
    viewModelScope.launch {
      val removedCount = appScope.async {
        val count = fileStorage.purgeExpiredTrash(nowEpochMillis = now, retentionMillis = 0L)
        logcat(LogPriority.INFO) { "Empty Trash committed: purged=$count" }
        count
      }.await()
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

  private fun loadCurrentDirectory() {
    val currentDir = _uiState.value.currentDirectory ?: storageRoot
    loadDirectory(targetDirectory = currentDir, updateNavigationState = false)
  }

  private fun loadDirectory(
    targetDirectory: File,
    updateNavigationState: Boolean,
    clearSelectedType: Boolean = false,
  ) {
    currentDirectoryJob?.cancel()
    currentDirectoryJob = viewModelScope.launch {
      val startMark = TimeSource.Monotonic.markNow()
      val snapshot = withContext(ioDispatcher) {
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
          rawTarget.takeIf { isAllowed && it.isDirectory } ?: rootCanonical
        }
        val parentLabel = if (dirCanonical == rootCanonical) "Internal storage" else dirCanonical.name
        val rawEntries = fileStorage.listDirectory(dirCanonical).filter { !it.name.startsWith(".") }
        val folders = mutableListOf<FileEntryItem>()
        val files = mutableListOf<FileEntryItem>()
        for (entry in rawEntries) {
          val item = buildEntryItem(entry, rootCanonical, parentLabel)
          if (item.isDirectory) folders.add(item) else files.add(item)
        }
        val storageSummary = storageSummaryProvider(rootCanonical)
        DirectorySnapshot(
          directory = dirCanonical,
          isAtRoot = dirCanonical == rootCanonical,
          breadcrumbs = buildBreadcrumbs(rootCanonical, dirCanonical),
          storageSummary = storageSummary,
          folders = folders,
          files = files,
          now = clockMillis(),
        )
      } ?: return@launch
      logcat(LogPriority.DEBUG) {
        "Loaded directory: name=${snapshot.directory.name}, folders=${snapshot.folders.size}, " +
          "files=${snapshot.files.size}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      val visibleFolders = snapshot.folders
        .filterNot { it.documentId in inFlightTrashIds }
        .map { it.withFolderSize() }
      val visibleFiles = snapshot.files.filterNot { it.documentId in inFlightTrashIds }
      _uiState.update { state ->
        state.copy(
          activeLens = if (updateNavigationState) FilesLens.FOLDERS else state.activeLens,
          activeDossierId = if (updateNavigationState) null else state.activeDossierId,
          selectedPaths = if (updateNavigationState) emptySet() else state.selectedPaths,
          selectedType = if (clearSelectedType) null else state.selectedType,
          typeFiles = if (clearSelectedType) emptyList() else state.typeFiles,
          currentDirectory = snapshot.directory,
          isAtStorageRoot = snapshot.isAtRoot,
          breadcrumbs = snapshot.breadcrumbs,
          storageSummary = snapshot.storageSummary,
          folders = sortEntries(visibleFolders, state.sortOrder),
          files = sortEntries(visibleFiles, state.sortOrder),
          isLoading = false,
          nowEpochMillis = snapshot.now,
        )
      }
    }
  }

  private fun loadReclaimableAndScanned() {
    loadScannedBuckets()
    loadReclaimableBytes()
  }

  @Suppress("TooGenericExceptionCaught")
  private fun loadReclaimableBytes() {
    reclaimableJob?.cancel()
    reclaimableJob = viewModelScope.launch {
      val bytes = try {
        cleanupRepository.totalReclaimableBytes()
      } catch (e: CancellationException) {
        throw e
      } catch (e: RuntimeException) {
        logcat(LogPriority.WARN) { "Failed to compute reclaimable bytes: ${e.asLog()}" }
        0L
      }
      _uiState.update { it.copy(reclaimableBytes = bytes) }
    }
  }

  private fun loadScannedBuckets() {
    scannedBucketsJob?.cancel()
    scannedBucketsJob = viewModelScope.launch {
      val startMark = TimeSource.Monotonic.markNow()
      val rawDocs = fileStorage.scanDocuments()
      val diskIds = rawDocs.map { it.id }.toSet()
      purgedDocIds.removeAll(diskIds)
      val docs = rawDocs.filterNot { it.id in inFlightTrashIds }
      setScannedDocs(docs)
      hasLoadedScannedDocs = true
      val now = clockMillis()
      val typeSummaries = buildTypeSummaries(docs)
      logcat(LogPriority.DEBUG) {
        "Loaded type buckets: docs=${docs.size}, categories=${typeSummaries.size}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      _uiState.update { state ->
        val rebuiltDossiers = buildDossierModels(
          nowEpochMillis = now,
          trashedIds = state.trashedItems.map { it.document.id }.toSet(),
        )
        val activeDossier = state.activeDossierId?.let { id -> rebuiltDossiers.firstOrNull { it.id == id } }
        val activeTypeFiles = state.selectedType?.let { selected ->
          sortEntries(filterDocsByCategory(docs, selected).map { it.toFileEntryItem() }, state.sortOrder)
        }.orEmpty()
        state.copy(
          folders = sortEntries(state.folders.map { it.withFolderSize() }, state.sortOrder),
          actionSheetItem = state.actionSheetItem?.withFolderSize(),
          detailsTarget = state.detailsTarget?.withFolderSize(),
          typeSummaries = typeSummaries,
          typeFiles = activeTypeFiles,
          dossiers = rebuiltDossiers,
          activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, activeDossier),
          nowEpochMillis = now,
        )
      }
    }
  }

  private fun loadTrash() {
    trashJob?.cancel()
    trashJob = viewModelScope.launch {
      val startMark = TimeSource.Monotonic.markNow()
      val now = clockMillis()
      val diskItems = fileStorage.listTrashedDocuments()
        .filterNot { it.id in inFlightRestoreIds }
        .map { doc ->
          TrashedEntryItem(
            document = doc,
            documentType = if (doc.isDirectory) DocumentType.OTHER else DocumentTypeResolver.resolve(doc.displayName),
            daysRemaining = computeTrashDaysRemaining(doc.trashedAtEpochMillis, now),
          )
        }
      val diskIds = diskItems.map { it.document.id }.toSet()
      _uiState.update { state ->
        val pendingOptimistic = state.trashedItems.filter {
          it.document.id in inFlightTrashIds && it.document.id !in diskIds
        }
        val merged = pendingOptimistic + diskItems
        val totalBytes = merged.sumOf { it.document.sizeBytes }
        logcat(LogPriority.DEBUG) {
          "Loaded trash: items=${merged.size}, totalBytes=$totalBytes, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        val rebuiltDossiers = buildDossierModels(
          nowEpochMillis = now,
          trashedIds = merged.map { it.document.id }.toSet(),
        )
        val activeDossier = state.activeDossierId?.let { id -> rebuiltDossiers.firstOrNull { it.id == id } }
        state.copy(
          trashedItems = merged,
          totalTrashBytes = totalBytes,
          dossiers = rebuiltDossiers,
          activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, activeDossier),
          nowEpochMillis = now,
        )
      }
    }
  }

  private suspend fun loadFolderPickerDirectory(
    items: List<FileEntryItem>,
    mode: FolderPickerMode,
    directory: File,
  ) {
    val state = withContext(ioDispatcher) {
      val rootCanonical = storageRoot.canonicalFile
      val rawTarget = directory.canonicalFile
      val target = if (rawTarget == rootCanonical || rawTarget.path.startsWith(rootCanonical.path + File.separator)) {
        rawTarget
      } else {
        rootCanonical
      }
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
    _uiState.update { it.copy(folderPicker = state) }
  }

  private fun filterDocsByCategory(
    docs: List<DocumentMetadata>,
    category: FileTypeCategory,
  ): List<DocumentMetadata> = docs.filter { FileTypeCategory.resolve(it.displayName, it.type) == category }

  private fun buildTypeSummaries(docs: List<DocumentMetadata>): List<BucketSummary<FileTypeCategory>> =
    docs
      .groupBy { FileTypeCategory.resolve(it.displayName, it.type) }
      .entries
      .map { (category, matches) ->
        BucketSummary(
          bucket = category,
          fileCount = matches.size,
          totalBytes = matches.sumOf { it.sizeBytes },
        )
      }
      .sortedWith(
        compareBy<BucketSummary<FileTypeCategory>> { it.bucket == FileTypeCategory.OTHER }
          .thenByDescending { it.fileCount }
          .thenByDescending { it.totalBytes }
          .thenBy { it.bucket.label },
      )

  private fun normalizeDossierFilter(
    currentFilter: DossierFilter,
    activeDossier: DossierCardUiModel?,
  ): DossierFilter {
    if (activeDossier == null) return DossierFilter.All
    if (currentFilter == DossierFilter.All) return currentFilter
    return if (currentFilter in availableDossierFilters(activeDossier.files)) currentFilter else DossierFilter.All
  }

  private fun hiddenDossierDocumentIds(
    extraHiddenIds: Set<DocumentId> = emptySet(),
    trashedIds: Set<DocumentId> = _uiState.value.trashedItems.map { it.document.id }.toSet(),
  ): Set<DocumentId> =
    (inFlightTrashIds + trashedIds + purgedDocIds + extraHiddenIds) - inFlightRestoreIds

  private fun buildDossierModels(
    nowEpochMillis: Long,
    extraHiddenIds: Set<DocumentId> = emptySet(),
    trashedIds: Set<DocumentId> = _uiState.value.trashedItems.map { it.document.id }.toSet(),
  ): List<DossierCardUiModel> {
    val metadataById = cachedScannedDocs.associateBy { it.id }
    val hiddenIds = hiddenDossierDocumentIds(extraHiddenIds = extraHiddenIds, trashedIds = trashedIds)
    val deadlinesByDoc = observedInsights
      .filterIsInstance<Insight.Deadline>()
      .flatMap { dl -> dl.documentIds.map { it to dl } }
      .toMap()

    return observedDossiers
      .mapNotNull { dossier ->
        val visibleIds = dossier.documentIds.filterNot { it in hiddenIds }
        if (visibleIds.isEmpty()) return@mapNotNull null
        val entries = visibleIds.map { docId ->
          metadataById[docId]?.toFileEntryItem() ?: buildFallbackDossierItem(docId)
        }
        val folders = entries.map { it.parentLabel }.filter { it.isNotBlank() }.distinct()
        val deadline = visibleIds.firstNotNullOfOrNull { docId ->
          deadlinesByDoc[docId]?.let { dl ->
            formatDeadlineBadge(dl.dueDateIso, nowEpochMillis)?.let { badge ->
              DossierDeadlineUi(title = dl.title, dueDateIso = dl.dueDateIso, badgeLabel = badge)
            }
          }
        }
        DossierCardUiModel(
          id = dossier.id,
          name = dossier.name,
          isPinned = dossier.isPinned,
          fileCount = entries.size,
          folderCount = folders.size.coerceAtLeast(1),
          sourceLabels = folders,
          deadline = deadline,
          files = entries,
        )
      }
      .sortedWith(compareByDescending<DossierCardUiModel> { it.isPinned }.thenByDescending { it.fileCount })
  }

  private fun buildFallbackDossierItem(docId: DocumentId): FileEntryItem {
    val resolved = fileStorage.resolveFile(docId)
    val name = docId.relativePath.substringAfterLast('/')
    val docType = DocumentTypeResolver.resolve(name)
    val sourceLabel = DocumentMetadata(
      id = docId,
      displayName = name.ifBlank { "file" },
      type = docType,
      sizeBytes = 0L,
      lastModifiedEpochMillis = 0L,
    ).sourceLabel
    val parent = resolveDisplayParentLabel(docId.relativePath, sourceLabel)
    return FileEntryItem(
      file = resolved,
      documentId = docId,
      name = name,
      isDirectory = false,
      documentType = docType,
      sizeBytes = null,
      childCount = null,
      lastModifiedEpochMillis = 0L,
      parentLabel = parent,
      relativePath = docId.relativePath,
      badge = badgesByDocumentId[docId],
      dossierName = dossierNamesByDocumentId[docId],
    )
  }

  private fun buildEntryItem(file: File, rootCanonical: File, parentName: String): FileEntryItem {
    val canonical = file.canonicalFile
    val rootPrefix = rootCanonical.path + File.separator
    val relativePath = if (canonical.path.startsWith(rootPrefix)) {
      canonical.relativeTo(rootCanonical).invariantSeparatorsPath
    } else {
      file.name
    }
    val docId = if (canonical.path.startsWith(rootPrefix)) {
      DocumentId(relativePath)
    } else {
      null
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
      badge = if (file.isDirectory) null else docId?.let { badgesByDocumentId[it] },
      dossierName = if (file.isDirectory) null else docId?.let { dossierNamesByDocumentId[it] },
    )
  }

  private fun DocumentMetadata.toFileEntryItem(): FileEntryItem {
    val resolvedFile = fileStorage.resolveFile(id)
    val parentLabel = resolveDisplayParentLabel(id.relativePath, sourceLabel)
    return FileEntryItem(
      file = resolvedFile,
      documentId = id,
      name = displayName,
      isDirectory = false,
      documentType = type,
      sizeBytes = sizeBytes,
      childCount = null,
      lastModifiedEpochMillis = lastModifiedEpochMillis,
      parentLabel = parentLabel,
      relativePath = id.relativePath,
      badge = badgesByDocumentId[id],
      dossierName = dossierNamesByDocumentId[id],
    )
  }

  private fun reapplyDecorations() {
    val now = clockMillis()
    _uiState.update { state ->
      val rebuiltDossiers = buildDossierModels(
        nowEpochMillis = now,
        trashedIds = state.trashedItems.map { it.document.id }.toSet(),
      )
      val activeDossier = state.activeDossierId?.let { id -> rebuiltDossiers.firstOrNull { it.id == id } }
      state.copy(
        files = state.files.map { it.withSemantics() },
        typeFiles = state.typeFiles.map { it.withSemantics() },
        dossiers = rebuiltDossiers,
        activeDossierFilter = normalizeDossierFilter(state.activeDossierFilter, activeDossier),
        nowEpochMillis = now,
      )
    }
  }

  private fun FileEntryItem.withSemantics(): FileEntryItem = copy(
    badge = documentId?.let { badgesByDocumentId[it] },
    dossierName = documentId?.let { dossierNamesByDocumentId[it] },
  )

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

  private fun setScannedDocs(docs: List<DocumentMetadata>) {
    cachedScannedDocs = docs
    folderSizesByRelativePath = computeFolderSizes(docs)
  }

  private fun isExcludedDirectory(relativePath: String): Boolean =
    FileStorageRepository.DEFAULT_EXCLUDED_RELATIVE_DIRS.any { excluded ->
      relativePath == excluded || relativePath.startsWith("$excluded/")
    }

  private fun FileEntryItem.withFolderSize(): FileEntryItem {
    if (!isDirectory) return this
    val resolvedSize = when {
      documentId == null || childCount == null || isExcludedDirectory(relativePath) -> null
      hasLoadedScannedDocs -> folderSizesByRelativePath[relativePath] ?: 0L
      childCount == 0 -> 0L
      else -> null
    }
    return if (resolvedSize == sizeBytes) this else copy(sizeBytes = resolvedSize)
  }

  private fun sortEntries(items: List<FileEntryItem>, order: FilesSortOrder): List<FileEntryItem> =
    when (order) {
      FilesSortOrder.NAME -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
      FilesSortOrder.NEWEST -> items.sortedWith(
        compareByDescending<FileEntryItem> { it.lastModifiedEpochMillis }
          .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
      )
      FilesSortOrder.LARGEST -> items.sortedWith(
        compareByDescending<FileEntryItem> { it.sizeBytes != null }
          .thenByDescending { it.sizeBytes ?: Long.MIN_VALUE }
          .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
      )
    }

  private fun buildBadgesMap(insights: List<Insight>, nowEpochMillis: Long): Map<DocumentId, FileBadge> {
    val result = HashMap<DocumentId, FileBadge>()
    for (insight in insights) {
      when (insight) {
        is Insight.Deadline -> {
          val label = formatDeadlineBadge(insight.dueDateIso, nowEpochMillis) ?: continue
          for (docId in insight.documentIds) {
            result[docId] = FileBadge(label = label, kind = FileBadgeKind.DEADLINE)
          }
        }
        is Insight.Duplicate -> {
          for (member in insight.group.members) {
            if (member.id != insight.group.suggestedKeepId && member.id !in result) {
              result[member.id] = FileBadge(label = "Duplicate", kind = FileBadgeKind.DUPLICATE)
            }
          }
        }
        else -> Unit
      }
    }
    return result
  }

  private fun buildDossierNameMap(dossiers: List<Dossier>): Map<DocumentId, String> {
    val result = HashMap<DocumentId, String>()
    for (dossier in dossiers) {
      for (docId in dossier.documentIds) {
        if (docId !in result) {
          result[docId] = dossier.name
        }
      }
    }
    return result
  }

  private data class TrashBatchOutcome(
    val trashedPairs: List<Pair<DocumentId, String>>,
    val failedIds: Set<DocumentId>,
  )

  private data class DirectorySnapshot(
    val directory: File,
    val isAtRoot: Boolean,
    val breadcrumbs: List<BreadcrumbSegment>,
    val storageSummary: StorageSummary?,
    val folders: List<FileEntryItem>,
    val files: List<FileEntryItem>,
    val now: Long,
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
    val NoOpIndexSyncTrigger = object : IndexSyncTrigger {
      override fun requestImmediateSync() = Unit
    }
  }
}

internal fun resolveDisplayParentLabel(
  relativePath: String,
  sourceLabel: String,
): String {
  val normalized = relativePath.replace('\\', '/')
  val lower = normalized.lowercase(Locale.ROOT)
  if (lower.startsWith("android/media/") || lower.startsWith("whatsapp/") || "/whatsapp" in lower) {
    return if ("whatsapp" in lower) "WhatsApp" else sourceLabel
  }
  val leafParent = normalized.substringBeforeLast('/', missingDelimiterValue = "")
    .substringAfterLast('/')
  if (leafParent.isBlank()) return sourceLabel
  val lowerLeaf = leafParent.lowercase(Locale.ROOT)
  if (lowerLeaf == "sent" || lowerLeaf == "private") {
    return sourceLabel.ifBlank { leafParent }
  }
  return leafParent
}

internal fun computeFolderSizes(documents: List<DocumentMetadata>): Map<String, Long> {
  if (documents.isEmpty()) return emptyMap()
  val sizes = HashMap<String, Long>()
  for (doc in documents) {
    val bytes = doc.sizeBytes
    if (bytes <= 0L) continue
    val path = doc.id.relativePath
    var slashIndex = path.lastIndexOf('/')
    while (slashIndex > 0) {
      val dirPath = path.substring(0, slashIndex)
      sizes[dirPath] = (sizes[dirPath] ?: 0L) + bytes
      slashIndex = path.lastIndexOf('/', startIndex = slashIndex - 1)
    }
  }
  return sizes
}
