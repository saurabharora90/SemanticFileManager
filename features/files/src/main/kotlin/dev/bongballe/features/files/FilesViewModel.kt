package dev.bongballe.features.files

import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.files.DocumentTypeResolver
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.Insight
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class FilesViewModel internal constructor(
  private val fileStorage: FileStorageRepository,
  private val storageRootProvider: StorageRootProvider,
  private val insightRepository: InsightRepository,
  private val dossierRepository: DossierRepository,
  private val ioDispatcher: CoroutineDispatcher,
  private val clockMillis: () -> Long,
  private val availableBytesProvider: (File) -> Long,
) : ViewModel() {

  @Inject
  constructor(
    fileStorage: FileStorageRepository,
    storageRootProvider: StorageRootProvider,
    insightRepository: InsightRepository,
    dossierRepository: DossierRepository,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
  ) : this(
    fileStorage = fileStorage,
    storageRootProvider = storageRootProvider,
    insightRepository = insightRepository,
    dossierRepository = dossierRepository,
    ioDispatcher = ioDispatcher,
    clockMillis = { System.currentTimeMillis() },
    availableBytesProvider = { root ->
      try {
        StatFs(root.absolutePath).availableBytes
      } catch (_: IllegalArgumentException) {
        0L
      }
    },
  )

  private val snackbarIds = AtomicLong(1L)
  private val storageRoot: File
    get() = storageRootProvider.externalStorageRoot

  private val _uiState = MutableStateFlow(
    FilesUiState(
      currentDirectory = storageRoot,
      nowEpochMillis = clockMillis(),
    ),
  )
  val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()

  private var badgesByDocumentId: Map<DocumentId, FileBadge> = emptyMap()
  private var dossierNamesByDocumentId: Map<DocumentId, String> = emptyMap()
  private var cachedScannedDocs: List<DocumentMetadata> = emptyList()

  init {
    observeSemanticMetadata()
    refresh()
  }

  private fun observeSemanticMetadata() {
    viewModelScope.launch {
      insightRepository.observeInsights()
        .catch { /* Keep filesystem browsing functional even if index stream errors. */ }
        .collect { insights ->
          badgesByDocumentId = buildBadgesMap(insights, clockMillis())
          reapplyDecorations()
        }
    }
    viewModelScope.launch {
      dossierRepository.observeDossiers()
        .catch { /* Keep filesystem browsing functional even if dossier stream errors. */ }
        .collect { dossiers ->
          dossierNamesByDocumentId = buildDossierNameMap(dossiers)
          reapplyDecorations()
        }
    }
  }

  fun selectLens(lens: FilesLens) {
    _uiState.update { it.copy(activeLens = lens) }
    when (lens) {
      FilesLens.FOLDERS -> loadCurrentDirectory()
      FilesLens.SOURCES, FilesLens.TYPES -> loadScannedBuckets()
      FilesLens.TRASH -> loadTrash()
      FilesLens.DOSSIERS -> Unit
    }
  }

  fun toggleViewMode() {
    _uiState.update { state ->
      val next = if (state.viewMode == FilesViewMode.LIST) FilesViewMode.GRID else FilesViewMode.LIST
      state.copy(viewMode = next)
    }
  }

  fun setSortOrder(order: FilesSortOrder) {
    _uiState.update { state ->
      state.copy(
        sortOrder = order,
        files = sortFiles(state.files, order),
        sourceFiles = sortFiles(state.sourceFiles, order),
        typeFiles = sortFiles(state.typeFiles, order),
      )
    }
  }

  fun navigateToDirectory(directory: File) {
    viewModelScope.launch {
      val rootCanonical = withContext(ioDispatcher) { storageRoot.canonicalFile }
      val targetCanonical = withContext(ioDispatcher) { directory.canonicalFile }
      val isAllowed = targetCanonical == rootCanonical ||
        targetCanonical.path.startsWith(rootCanonical.path + File.separator)
      if (!isAllowed || !targetCanonical.isDirectory) return@launch
      _uiState.update { it.copy(activeLens = FilesLens.FOLDERS, currentDirectory = targetCanonical) }
      loadCurrentDirectory()
    }
  }

  fun navigateToStorageRoot() {
    _uiState.update {
      it.copy(
        activeLens = FilesLens.FOLDERS,
        currentDirectory = storageRoot,
        selectedSource = null,
        selectedType = null,
      )
    }
    loadCurrentDirectory()
  }

  fun navigateUp(): Boolean {
    val state = _uiState.value
    return when {
      state.activeLens == FilesLens.SOURCES && state.selectedSource != null -> {
        _uiState.update { it.copy(selectedSource = null, sourceFiles = emptyList()) }
        true
      }
      state.activeLens == FilesLens.TYPES && state.selectedType != null -> {
        _uiState.update { it.copy(selectedType = null, typeFiles = emptyList()) }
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

  fun selectSource(bucket: SourceBucket?) {
    _uiState.update { it.copy(selectedSource = bucket) }
    if (bucket != null) {
      val now = clockMillis()
      val filtered = cachedScannedDocs
        .filter { it.scanRoot in bucket.scanRoots }
        .map { it.toFileEntryItem() }
      _uiState.update { state ->
        state.copy(
          sourceFiles = sortFiles(filtered, state.sortOrder),
          nowEpochMillis = now,
        )
      }
    } else {
      _uiState.update { it.copy(sourceFiles = emptyList()) }
    }
  }

  fun selectType(bucket: TypeBucket?) {
    _uiState.update { it.copy(selectedType = bucket) }
    if (bucket != null) {
      val now = clockMillis()
      val filtered = cachedScannedDocs
        .filter { it.type in bucket.documentTypes }
        .map { it.toFileEntryItem() }
      _uiState.update { state ->
        state.copy(
          typeFiles = sortFiles(filtered, state.sortOrder),
          nowEpochMillis = now,
        )
      }
    } else {
      _uiState.update { it.copy(typeFiles = emptyList()) }
    }
  }

  fun refresh() {
    loadCurrentDirectory()
    loadScannedBuckets()
    loadTrash()
  }

  fun openActionSheet(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = item) }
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
      showMessage("Name cannot be empty")
      return
    }
    viewModelScope.launch {
      val renamed = fileStorage.renameFile(item.file, trimmed)
      if (renamed != null) {
        showMessage("Renamed to ${renamed.name}")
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
    viewModelScope.launch {
      val startDir = withContext(ioDispatcher) {
        val parent = item.file.parentFile?.takeIf { it.isDirectory }
        parent ?: storageRoot
      }
      loadFolderPickerDirectory(item = item, mode = mode, directory = startDir)
    }
  }

  fun navigateFolderPicker(directory: File) {
    val picker = _uiState.value.folderPicker ?: return
    viewModelScope.launch {
      loadFolderPickerDirectory(item = picker.source, mode = picker.mode, directory = directory)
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
    _uiState.update { it.copy(folderPicker = null) }
    viewModelScope.launch {
      val result = try {
        when (picker.mode) {
          FolderPickerMode.MOVE -> fileStorage.moveFile(picker.source.file, picker.currentDirectory)
          FolderPickerMode.COPY -> fileStorage.copyFile(picker.source.file, picker.currentDirectory)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: IllegalArgumentException) {
        showMessage(e.message ?: "Cannot place item in that folder")
        return@launch
      }
      if (result != null) {
        val verb = if (picker.mode == FolderPickerMode.MOVE) "Moved" else "Copied"
        showMessage("$verb ${picker.source.name} to ${picker.currentDirectory.name.ifBlank { "Internal storage" }}")
        refresh()
      } else {
        val verb = if (picker.mode == FolderPickerMode.MOVE) "move" else "copy"
        showMessage("Could not $verb ${picker.source.name}")
      }
    }
  }

  fun trashFile(item: FileEntryItem) {
    _uiState.update { it.copy(actionSheetItem = null) }
    val docId = item.documentId
    if (item.isDirectory || docId == null) {
      showMessage("Only files inside storage can be moved to Trash")
      return
    }
    viewModelScope.launch {
      try {
        val trashed = fileStorage.trashDocument(docId, clockMillis())
        _uiState.update { state ->
          state.copy(
            snackbarEvent = FilesSnackbarEvent.UndoTrash(
              id = snackbarIds.getAndIncrement(),
              documentId = trashed.id,
              displayName = trashed.displayName,
            ),
          )
        }
        refresh()
      } catch (e: CancellationException) {
        throw e
      } catch (_: IOException) {
        showMessage("Could not move ${item.name} to Trash")
      }
    }
  }

  fun undoTrash(documentId: DocumentId, displayName: String) {
    viewModelScope.launch {
      val restored = fileStorage.restoreDocument(documentId)
      if (restored) {
        showMessage("Restored $displayName")
        refresh()
      } else {
        showMessage("Could not restore $displayName")
      }
    }
  }

  fun restoreTrashedDocument(item: TrashedEntryItem) {
    undoTrash(item.document.id, item.document.displayName)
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
    viewModelScope.launch {
      val removedCount = fileStorage.purgeExpiredTrash(nowEpochMillis = clockMillis(), retentionMillis = 0L)
      showMessage(if (removedCount == 1) "Deleted 1 item" else "Deleted $removedCount items")
      loadTrash()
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
    viewModelScope.launch {
      val currentDir = _uiState.value.currentDirectory ?: storageRoot
      val snapshot = withContext(ioDispatcher) {
        val rootCanonical = storageRoot.canonicalFile
        val dirCanonical = currentDir.canonicalFile.takeIf { it.isDirectory } ?: rootCanonical
        val rawEntries = fileStorage.listDirectory(dirCanonical)
          .filter { !it.name.startsWith(".") }
        val folders = mutableListOf<FileEntryItem>()
        val files = mutableListOf<FileEntryItem>()
        for (entry in rawEntries) {
          val item = buildEntryItem(entry, rootCanonical)
          if (item.isDirectory) folders.add(item) else files.add(item)
        }
        val freeBytes = availableBytesProvider(rootCanonical)
        DirectorySnapshot(
          directory = dirCanonical,
          isAtRoot = dirCanonical == rootCanonical,
          breadcrumbs = buildBreadcrumbs(rootCanonical, dirCanonical),
          freeSpaceLabel = "${formatByteSize(freeBytes)} free",
          folders = folders,
          files = files,
          now = clockMillis(),
        )
      }
      _uiState.update { state ->
        state.copy(
          currentDirectory = snapshot.directory,
          isAtStorageRoot = snapshot.isAtRoot,
          breadcrumbs = snapshot.breadcrumbs,
          freeSpaceLabel = snapshot.freeSpaceLabel,
          folders = snapshot.folders,
          files = sortFiles(snapshot.files, state.sortOrder),
          isLoading = false,
          nowEpochMillis = snapshot.now,
        )
      }
    }
  }

  private fun loadScannedBuckets() {
    viewModelScope.launch {
      val docs = fileStorage.scanDocuments()
      cachedScannedDocs = docs
      val now = clockMillis()
      val sourceSummaries = SourceBucket.entries.map { bucket ->
        val matches = docs.filter { it.scanRoot in bucket.scanRoots }
        BucketSummary(bucket = bucket, fileCount = matches.size, totalBytes = matches.sumOf { it.sizeBytes })
      }
      val typeSummaries = TypeBucket.entries.map { bucket ->
        val matches = docs.filter { it.type in bucket.documentTypes }
        BucketSummary(bucket = bucket, fileCount = matches.size, totalBytes = matches.sumOf { it.sizeBytes })
      }
      _uiState.update { state ->
        val activeSourceFiles = state.selectedSource?.let { selected ->
          sortFiles(docs.filter { it.scanRoot in selected.scanRoots }.map { it.toFileEntryItem() }, state.sortOrder)
        }.orEmpty()
        val activeTypeFiles = state.selectedType?.let { selected ->
          sortFiles(docs.filter { it.type in selected.documentTypes }.map { it.toFileEntryItem() }, state.sortOrder)
        }.orEmpty()
        state.copy(
          sourceSummaries = sourceSummaries,
          sourceFiles = activeSourceFiles,
          typeSummaries = typeSummaries,
          typeFiles = activeTypeFiles,
          nowEpochMillis = now,
        )
      }
    }
  }

  private fun loadTrash() {
    viewModelScope.launch {
      val now = clockMillis()
      val items = fileStorage.listTrashedDocuments().map { doc ->
        TrashedEntryItem(
          document = doc,
          documentType = DocumentTypeResolver.resolve(doc.displayName),
          daysRemaining = computeTrashDaysRemaining(doc.trashedAtEpochMillis, now),
        )
      }
      _uiState.update { state ->
        state.copy(
          trashedItems = items,
          totalTrashBytes = items.sumOf { it.document.sizeBytes },
          nowEpochMillis = now,
        )
      }
    }
  }

  private suspend fun loadFolderPickerDirectory(
    item: FileEntryItem,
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
      val sourceCanonical = item.file.canonicalFile
      val sourceSelfPrefix = sourceCanonical.path + File.separator
      val subdirs = fileStorage.listDirectory(target)
        .filter { child ->
          if (!child.isDirectory || child.name.startsWith(".")) return@filter false
          if (item.isDirectory) {
            val childCanonical = child.canonicalFile
            childCanonical != sourceCanonical && !childCanonical.path.startsWith(sourceSelfPrefix)
          } else {
            true
          }
        }
      val canConfirmHere = mode == FolderPickerMode.COPY || target != sourceCanonical.parentFile
      FolderPickerState(
        mode = mode,
        source = item,
        currentDirectory = target,
        breadcrumbs = buildBreadcrumbs(rootCanonical, target),
        subdirectories = subdirs,
        canConfirmHere = canConfirmHere,
      )
    }
    _uiState.update { it.copy(folderPicker = state) }
  }

  private fun buildEntryItem(file: File, rootCanonical: File): FileEntryItem {
    val canonical = file.canonicalFile
    val rootPrefix = rootCanonical.path + File.separator
    val relativePath = if (canonical.path.startsWith(rootPrefix)) {
      canonical.relativeTo(rootCanonical).invariantSeparatorsPath
    } else {
      file.name
    }
    val docId = if (!file.isDirectory && canonical.path.startsWith(rootPrefix)) {
      DocumentId(relativePath)
    } else {
      null
    }
    val childCount = if (file.isDirectory) {
      file.listFiles { _, name -> !name.startsWith(".") }?.size ?: 0
    } else {
      null
    }
    val parentName = file.parentFile?.let { parent ->
      if (parent.canonicalFile == rootCanonical) "Internal storage" else parent.name
    }.orEmpty()
    return FileEntryItem(
      file = file,
      documentId = docId,
      name = file.name,
      isDirectory = file.isDirectory,
      documentType = if (file.isDirectory) DocumentType.OTHER else DocumentTypeResolver.resolve(file.name),
      sizeBytes = if (file.isDirectory) 0L else file.length().coerceAtLeast(0L),
      childCount = childCount,
      lastModifiedEpochMillis = file.lastModified(),
      parentLabel = parentName,
      relativePath = relativePath,
      badge = docId?.let { badgesByDocumentId[it] },
      dossierName = docId?.let { dossierNamesByDocumentId[it] },
    )
  }

  private fun DocumentMetadata.toFileEntryItem(): FileEntryItem {
    val resolvedFile = fileStorage.resolveFile(id)
    val parentLabel = resolvedFile.parentFile?.name ?: scanRoot.relativeDir.substringAfterLast('/')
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
    _uiState.update { state ->
      state.copy(
        files = state.files.map { it.withSemantics() },
        sourceFiles = state.sourceFiles.map { it.withSemantics() },
        typeFiles = state.typeFiles.map { it.withSemantics() },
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

  private fun sortFiles(items: List<FileEntryItem>, order: FilesSortOrder): List<FileEntryItem> =
    when (order) {
      FilesSortOrder.NAME -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
      FilesSortOrder.NEWEST -> items.sortedByDescending { it.lastModifiedEpochMillis }
      FilesSortOrder.LARGEST -> items.sortedByDescending { it.sizeBytes }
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

  private data class DirectorySnapshot(
    val directory: File,
    val isAtRoot: Boolean,
    val breadcrumbs: List<BreadcrumbSegment>,
    val freeSpaceLabel: String,
    val folders: List<FileEntryItem>,
    val files: List<FileEntryItem>,
    val now: Long,
  )
}
