package dev.bongballe.features.cleanup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.CleanupRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.deriveSourceLabel
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class CleanupViewModel internal constructor(
  private val insightRepository: InsightRepository,
  private val cleanupRepository: CleanupRepository,
  private val fileStorage: FileStorageRepository,
  private val indexSyncTrigger: IndexSyncTrigger,
  private val documentIndexer: DocumentIndexer,
  private val appScope: CoroutineScope,
  private val clockMillis: () -> Long,
  autoLoad: Boolean,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

  @Inject
  constructor(
    insightRepository: InsightRepository,
    cleanupRepository: CleanupRepository,
    fileStorage: FileStorageRepository,
    indexSyncTrigger: IndexSyncTrigger,
    documentIndexer: DocumentIndexer,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    insightRepository = insightRepository,
    cleanupRepository = cleanupRepository,
    fileStorage = fileStorage,
    indexSyncTrigger = indexSyncTrigger,
    documentIndexer = documentIndexer,
    appScope = appScope,
    clockMillis = { System.currentTimeMillis() },
    autoLoad = true,
    ioDispatcher = ioDispatcher,
  )

  val ioContext: CoroutineContext
    get() = ioDispatcher

  private val snackbarIds = AtomicLong(1L)
  private val _uiState = MutableStateFlow(CleanupUiState(nowEpochMillis = clockMillis()))
  val uiState: StateFlow<CleanupUiState> = _uiState.asStateFlow()

  private var initializedGroups: Set<InsightId> = emptySet()
  private var duplicateSelections: Map<InsightId, Set<DocumentId>> = emptyMap()
  private var largeFileSelections: Set<DocumentId> = emptySet()
  private var optimisticallyTrashedIds: Set<DocumentId> = emptySet()
  private var latestDuplicateInsights: List<Insight.Duplicate> = emptyList()
  private var latestLargeFiles: List<DocumentMetadata> = emptyList()
  private var insightsLoaded = false
  private var largeFilesLoaded = false

  init {
    if (autoLoad) {
      observeDuplicates()
      observeIndexCompletion()
      refreshLargeFiles()
    }
  }

  private fun observeDuplicates() {
    viewModelScope.launch {
      insightRepository.observeInsights(includeDismissed = false).collect { insights ->
        latestDuplicateInsights = insights
          .filterIsInstance<Insight.Duplicate>()
          .sortedByDescending { it.group.reclaimableBytes }
        val activeIds = latestDuplicateInsights.map { it.id }.toSet()
        initializedGroups = initializedGroups.intersect(activeIds)
        duplicateSelections = duplicateSelections.filterKeys { it in activeIds }

        val mutableSelections = duplicateSelections.toMutableMap()
        val mutableInitialized = initializedGroups.toMutableSet()
        for (insight in latestDuplicateInsights) {
          val validMemberIds = insight.group.members.map { it.id }.toSet()
          if (insight.id !in mutableInitialized) {
            mutableSelections[insight.id] = insight.group.members
              .filter { it.id != insight.group.suggestedKeepId }
              .map { it.id }
              .toSet()
            mutableInitialized.add(insight.id)
          } else {
            val retained = mutableSelections[insight.id].orEmpty().intersect(validMemberIds)
            mutableSelections[insight.id] = if (retained.size >= validMemberIds.size) {
              validMemberIds - insight.group.suggestedKeepId
            } else {
              retained
            }
          }
        }
        initializedGroups = mutableInitialized
        duplicateSelections = mutableSelections
        insightsLoaded = true
        pruneOptimisticallyTrashedIds()
        publishState()
      }
    }
  }

  private fun observeIndexCompletion() {
    viewModelScope.launch {
      var sawInitial = false
      documentIndexer.progress.collect { progress ->
        if (!sawInitial) {
          sawInitial = true
          return@collect
        }
        if (progress is IndexProgress.Completed) {
          refreshLargeFiles()
        }
      }
    }
  }

  private fun refreshLargeFiles() {
    viewModelScope.launch {
      val now = clockMillis()
      val large = cleanupRepository.findLargeAndStaleFiles(nowEpochMillis = now)
      latestLargeFiles = large
      val validLargeIds = large.map { it.id }.toSet()
      largeFileSelections = largeFileSelections.intersect(validLargeIds)
      largeFilesLoaded = true
      pruneOptimisticallyTrashedIds()
      publishState(nowEpochMillis = now)
    }
  }

  private fun pruneOptimisticallyTrashedIds() {
    if (!insightsLoaded || !largeFilesLoaded || optimisticallyTrashedIds.isEmpty()) return
    val persistedIds = buildSet {
      for (insight in latestDuplicateInsights) {
        for (member in insight.group.members) {
          add(member.id)
        }
      }
      for (large in latestLargeFiles) {
        add(large.id)
      }
    }
    optimisticallyTrashedIds = optimisticallyTrashedIds.intersect(persistedIds)
  }

  private fun publishState(nowEpochMillis: Long = clockMillis()) {
    val duplicateMemberIds = latestDuplicateInsights
      .flatMap { insight -> insight.group.members.map { it.id } }
      .toSet()
    val focusId = _uiState.value.focusInsightId
    val duplicateModels = latestDuplicateInsights.mapNotNull { insight ->
      val remainingMembers = insight.group.members.filter { it.id !in optimisticallyTrashedIds }
      if (remainingMembers.size < 2) return@mapNotNull null
      val sortedMembers = remainingMembers.sortedWith(
        compareByDescending<DocumentMetadata> { it.id == insight.group.suggestedKeepId }
          .thenByDescending { it.lastModifiedEpochMillis }
          .thenBy { it.displayName.lowercase() },
      )
      val effectiveKeepId = sortedMembers.firstOrNull { it.id == insight.group.suggestedKeepId }?.id
        ?: sortedMembers.first().id
      val selectedForGroup = duplicateSelections[insight.id]
        .orEmpty()
        .intersect(sortedMembers.map { it.id }.toSet())
      val normalizedSelection = if (selectedForGroup.size >= sortedMembers.size) {
        selectedForGroup - effectiveKeepId
      } else {
        selectedForGroup
      }
      val members = sortedMembers.map { meta ->
        CleanupMemberUiModel(
          documentId = meta.id,
          displayName = meta.displayName,
          type = meta.type,
          sizeBytes = meta.sizeBytes,
          sourceLabel = deriveSourceLabel(meta.id.relativePath),
          isSelectedForTrash = meta.id in normalizedSelection,
          isSuggestedKeep = meta.id == effectiveKeepId,
        )
      }
      CleanupDuplicateGroupUiModel(
        insightId = insight.id,
        kind = insight.group.kind,
        title = formatGroupTitle(insight.group.kind, members.size),
        rationale = formatGroupRationale(insight.group.kind, members),
        members = members,
        isHighlighted = focusId != null && insight.id.value == focusId,
      )
    }
    val largeModels = latestLargeFiles
      .filter { it.id !in duplicateMemberIds && it.id !in optimisticallyTrashedIds }
      .map { meta ->
        CleanupLargeFileUiModel(
          documentId = meta.id,
          displayName = meta.displayName,
          type = meta.type,
          sizeBytes = meta.sizeBytes,
          lastModifiedEpochMillis = meta.lastModifiedEpochMillis,
          sourceLabel = deriveSourceLabel(meta.id.relativePath),
          isSelectedForTrash = meta.id in largeFileSelections,
        )
      }
    _uiState.update { state ->
      val nextFilter = if (duplicateModels.isNotEmpty() && largeModels.isNotEmpty()) {
        state.activeFilter
      } else {
        CleanupFilter.All
      }
      state.copy(
        loaded = insightsLoaded && largeFilesLoaded,
        activeFilter = nextFilter,
        duplicateGroups = duplicateModels,
        largeFiles = largeModels,
        nowEpochMillis = nowEpochMillis,
      )
    }
  }

  fun setFocusInsightId(insightId: String?) {
    _uiState.update { it.copy(focusInsightId = insightId) }
    publishState()
  }

  fun selectFilter(filter: CleanupFilter) {
    _uiState.update { it.copy(activeFilter = filter) }
  }

  fun toggleDuplicateMemberForTrash(insightId: InsightId, documentId: DocumentId) {
    val group = _uiState.value.duplicateGroups.firstOrNull { it.insightId == insightId } ?: return
    val visibleMemberIds = group.members.map { it.documentId }.toSet()
    val currentSelected = duplicateSelections[insightId].orEmpty().intersect(visibleMemberIds)
    val nextSelected = if (documentId in currentSelected) {
      currentSelected - documentId
    } else {
      if (currentSelected.size + 1 >= visibleMemberIds.size) {
        showMessage("Keep at least one copy of this file.")
        return
      }
      currentSelected + documentId
    }
    duplicateSelections = duplicateSelections + (insightId to nextSelected)
    publishState()
  }

  fun toggleLargeFileForTrash(documentId: DocumentId) {
    largeFileSelections = if (documentId in largeFileSelections) {
      largeFileSelections - documentId
    } else {
      largeFileSelections + documentId
    }
    publishState()
  }

  fun ignoreDuplicateGroup(insightId: InsightId, onResolved: (Collection<InsightId>) -> Unit = {}) {
    viewModelScope.launch {
      appScope.async {
        insightRepository.updateStatus(insightId, InsightStatus.DISMISSED)
        onResolved(listOf(insightId))
        logcat(LOG_TAG, LogPriority.INFO) { "Dismissed duplicate insight group: id=${insightId.value}" }
      }.await()
      showMessage("Ignored duplicate group")
    }
  }

  fun moveSelectedToTrash(onResolved: (Collection<InsightId>) -> Unit = {}) {
    val currentState = _uiState.value
    if (currentState.isBusy || currentState.selectedCount == 0) return

    val selectedIds = LinkedHashSet<DocumentId>()
    val groupMembersByInsight = mutableListOf<Pair<InsightId, Set<DocumentId>>>()
    for (group in currentState.visibleDuplicateGroups) {
      val toTrash = group.members.filter { it.isSelectedForTrash }.map { it.documentId }
      if (toTrash.isNotEmpty()) {
        selectedIds.addAll(toTrash)
        groupMembersByInsight.add(group.insightId to toTrash.toSet())
      }
    }
    currentState.visibleLargeFiles
      .filter { it.isSelectedForTrash }
      .forEach { selectedIds.add(it.documentId) }

    val membersByInsightLookup = latestDuplicateInsights.associate {
      it.id to it.group.members.map { m -> m.id }.toSet()
    }
    val previouslyTrashed = optimisticallyTrashedIds
    val now = clockMillis()

    _uiState.update { it.copy(isBusy = true) }
    viewModelScope.launch {
      try {
        val outcome = appScope.async {
          val trashedPairs = mutableListOf<Pair<DocumentId, String>>()
          val trashedIds = mutableSetOf<DocumentId>()
          var failedCount = 0
          for (docId in selectedIds) {
            try {
              val trashed = fileStorage.trashDocument(docId, now)
              trashedPairs.add(trashed.id to trashed.displayName)
              trashedIds.add(docId)
            } catch (ce: CancellationException) {
              throw ce
            } catch (e: IOException) {
              failedCount++
              logcat(LOG_TAG, LogPriority.WARN) { "Trash failed for ${docId.relativePath}: ${e.asLog()}" }
            } catch (e: SecurityException) {
              failedCount++
              logcat(LOG_TAG, LogPriority.WARN) { "Trash denied for ${docId.relativePath}: ${e.asLog()}" }
            }
          }
          val resolvedInsights = mutableListOf<InsightId>()
          val allKnownTrashed = previouslyTrashed + trashedIds
          for ((insightId, _) in groupMembersByInsight) {
            val allMembers = membersByInsightLookup[insightId].orEmpty()
            val remainingCount = (allMembers - allKnownTrashed).size
            if (allMembers.size >= 2 && remainingCount <= 1) {
              insightRepository.updateStatus(insightId, InsightStatus.DONE)
              resolvedInsights.add(insightId)
            }
          }
          if (resolvedInsights.isNotEmpty()) {
            onResolved(resolvedInsights)
          }
          if (trashedPairs.isNotEmpty()) {
            indexSyncTrigger.requestImmediateSync()
          }
          logcat(LOG_TAG, LogPriority.INFO) {
            "Cleanup moved items to Trash: trashed=${trashedPairs.size}, failed=$failedCount, " +
              "resolvedInsights=${resolvedInsights.size}"
          }
          Triple(trashedPairs, resolvedInsights, failedCount)
        }.await()

        val (trashedPairs, resolvedInsights, failedCount) = outcome
        if (trashedPairs.isNotEmpty()) {
          val trashedIdSet = trashedPairs.map { it.first }.toSet()
          optimisticallyTrashedIds = optimisticallyTrashedIds + trashedIdSet
          largeFileSelections = largeFileSelections - trashedIdSet
          duplicateSelections = duplicateSelections.mapValues { (_, ids) -> ids - trashedIdSet }
          publishState()
          emitSnackbar(
            CleanupSnackbarEvent.UndoTrash(
              id = snackbarIds.getAndIncrement(),
              trashedItems = trashedPairs,
              resolvedInsightIds = resolvedInsights,
            ),
          )
        } else if (failedCount > 0) {
          showMessage("Could not move selected files to Trash.")
        }
      } finally {
        _uiState.update { it.copy(isBusy = false) }
      }
    }
  }

  fun undoTrash(trashedItems: List<Pair<DocumentId, String>>, resolvedInsightIds: List<InsightId>) {
    if (trashedItems.isEmpty()) return
    viewModelScope.launch {
      val restoredIds = appScope.async {
        val restored = mutableSetOf<DocumentId>()
        for ((id, _) in trashedItems) {
          try {
            if (fileStorage.restoreDocument(id)) restored.add(id)
          } catch (ce: CancellationException) {
            throw ce
          } catch (e: IOException) {
            logcat(LOG_TAG, LogPriority.WARN) { "Restore failed for ${id.relativePath}: ${e.asLog()}" }
          } catch (e: SecurityException) {
            logcat(LOG_TAG, LogPriority.WARN) { "Restore denied for ${id.relativePath}: ${e.asLog()}" }
          }
        }
        for (insightId in resolvedInsightIds) {
          insightRepository.updateStatus(insightId, InsightStatus.SEEN)
        }
        if (restored.isNotEmpty()) {
          indexSyncTrigger.requestImmediateSync()
        }
        logcat(LOG_TAG, LogPriority.INFO) {
          "Undid cleanup trash: restored=${restored.size}, reopenedInsights=${resolvedInsightIds.size}"
        }
        restored
      }.await()
      optimisticallyTrashedIds = optimisticallyTrashedIds - restoredIds
      publishState()
      refreshLargeFiles()
      showMessage("Restored files from Trash")
    }
  }

  fun resolveFile(documentId: DocumentId): File = fileStorage.resolveFile(documentId)

  fun showMessage(text: String) {
    emitSnackbar(CleanupSnackbarEvent.Message(id = snackbarIds.getAndIncrement(), text = text))
  }

  fun consumeSnackbar(id: Long) {
    _uiState.update { state ->
      state.copy(snackbarQueue = state.snackbarQueue.filterNot { it.id == id })
    }
  }

  private fun emitSnackbar(event: CleanupSnackbarEvent) {
    _uiState.update { state ->
      val head = state.snackbarQueue.firstOrNull()
      val nextQueue = if (head is CleanupSnackbarEvent.UndoTrash || event is CleanupSnackbarEvent.UndoTrash) {
        state.snackbarQueue + event
      } else {
        listOf(event)
      }
      state.copy(snackbarQueue = nextQueue)
    }
  }

  private fun formatGroupTitle(kind: DuplicateKind, memberCount: Int): String {
    val label = when (kind) {
      DuplicateKind.EXACT -> "Exact duplicate"
      DuplicateKind.VERSION_CHAIN -> "Version chain"
      DuplicateKind.NEAR -> "Similar files"
    }
    return "$label · $memberCount files"
  }

  private fun formatGroupRationale(kind: DuplicateKind, members: List<CleanupMemberUiModel>): String {
    val folderCount = members
      .map { it.documentId.relativePath.substringBeforeLast('/', "") }
      .distinct()
      .size
    return when (kind) {
      DuplicateKind.EXACT -> if (folderCount > 1) {
        "Identical file in $folderCount folders"
      } else {
        "Identical file copies in the same folder"
      }
      DuplicateKind.VERSION_CHAIN -> "Same document family, keeping newest copy"
      DuplicateKind.NEAR -> "Visually or closely matching files, keeping best copy"
    }
  }

  private companion object {
    const val LOG_TAG = "CleanupViewModel"
  }
}
