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
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatDuplicateGroupRationale
import dev.bongballe.libs.base.formatDuplicateGroupTitle
import dev.bongballe.libs.base.formatDuplicateLocationLabels
import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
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
import kotlin.time.TimeSource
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
import kotlinx.coroutines.withContext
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
  private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

  @Inject
  constructor(
    insightRepository: InsightRepository,
    cleanupRepository: CleanupRepository,
    fileStorage: FileStorageRepository,
    indexSyncTrigger: IndexSyncTrigger,
    documentIndexer: DocumentIndexer,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithDispatcherType(DispatcherType.DEFAULT) defaultDispatcher: CoroutineDispatcher,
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
    defaultDispatcher = defaultDispatcher,
  )

  val ioContext: CoroutineContext
    get() = ioDispatcher

  private val snackbarIds = AtomicLong(1L)
  private val mutationOpIds = AtomicLong(1L)
  private val _uiState = MutableStateFlow(CleanupUiState(nowEpochMillis = clockMillis()))
  val uiState: StateFlow<CleanupUiState> = _uiState.asStateFlow()

  private var initializedGroups: Set<InsightId> = emptySet()
  private var duplicateSelections: Map<InsightId, Set<DocumentId>> = emptyMap()
  private var largeFileSelections: Set<DocumentId> = emptySet()
  private var optimisticallyTrashedIds: Set<DocumentId> = emptySet()
  private val pendingTrashOps = LinkedHashMap<Long, Set<DocumentId>>()
  private var busyInsightIds: Set<InsightId> = emptySet()
  private var pendingFocusFilterReset: Boolean = false
  private var userSelectedFilter: Boolean = false
  private var latestDuplicateInsights: List<Insight.Duplicate> = emptyList()
  private var latestLargeFiles: List<DocumentMetadata> = emptyList()
  private var insightsLoaded = false
  private var publishedInsightsLoaded = false
  private var largeFilesLoaded = false
  private var rebuildGeneration = 0L
  private var publishedGeneration = 0L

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
            mutableSelections[insight.id] = mutableSelections[insight.id].orEmpty().intersect(validMemberIds)
          }
        }
        initializedGroups = mutableInitialized
        duplicateSelections = mutableSelections
        insightsLoaded = true
        pruneOptimisticallyTrashedIds()
        rebuildAndPublishState()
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
      refreshLargeFilesInternal()
    }
  }

  private suspend fun refreshLargeFilesInternal() {
    val now = clockMillis()
    val large = cleanupRepository.findLargeAndStaleFiles(nowEpochMillis = now)
    latestLargeFiles = large
    val validLargeIds = large.map { it.id }.toSet()
    largeFileSelections = largeFileSelections.intersect(validLargeIds)
    largeFilesLoaded = true
    pruneOptimisticallyTrashedIds()
    rebuildAndPublishState(nowEpochMillis = now)
  }

  private fun pruneOptimisticallyTrashedIds() {
    if (!insightsLoaded || !largeFilesLoaded || optimisticallyTrashedIds.isEmpty()) return
    val inFlightIds = HashSet<DocumentId>()
    for (ids in pendingTrashOps.values) {
      inFlightIds.addAll(ids)
    }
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
    optimisticallyTrashedIds = optimisticallyTrashedIds.intersect(persistedIds) + inFlightIds
  }

  private suspend fun rebuildAndPublishState(nowEpochMillis: Long = clockMillis()) {
    val generation = ++rebuildGeneration
    val duplicateInsightsSnapshot = latestDuplicateInsights
    val largeFilesSnapshot = latestLargeFiles
    val trashedIdsSnapshot = optimisticallyTrashedIds
    val currentInsightsLoaded = insightsLoaded
    val currentLargeFilesLoaded = largeFilesLoaded
    val startedAt = TimeSource.Monotonic.markNow()

    val projected = withContext(defaultDispatcher) {
      projectCleanupData(
        duplicateInsights = duplicateInsightsSnapshot,
        largeFiles = largeFilesSnapshot,
        optimisticallyTrashedIds = trashedIdsSnapshot,
        nowEpochMillis = nowEpochMillis,
      )
    }

    if (generation != rebuildGeneration) return

    val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds
    val focusId = _uiState.value.focusInsightId
    val duplicateModels = projected.duplicateGroups.map { base ->
      val selectedForGroup = duplicateSelections[base.insightId].orEmpty()
      val members = base.members.map { member ->
        val shouldTrash = member.documentId in selectedForGroup
        if (member.isSelectedForTrash == shouldTrash) member else member.copy(isSelectedForTrash = shouldTrash)
      }
      base.copy(
        members = members,
        isHighlighted = focusId != null && base.insightId.value == focusId,
        isBusy = base.insightId in busyInsightIds,
      )
    }
    val largeModels = projected.largeFiles.map { item ->
      val shouldTrash = item.documentId in largeFileSelections
      if (item.isSelectedForTrash == shouldTrash) item else item.copy(isSelectedForTrash = shouldTrash)
    }
    val nextAvailableFilters = computeAvailableCleanupFilters(duplicateModels, largeModels)
    val isLoaded = currentInsightsLoaded && currentLargeFilesLoaded
    val focusedGroup = focusId?.let { id -> duplicateModels.firstOrNull { it.insightId.value == id } }
    val focusedFilter = if (pendingFocusFilterReset && currentInsightsLoaded && focusedGroup != null) {
      focusedGroup.kind.toCleanupFilter()
    } else {
      null
    }
    if (pendingFocusFilterReset && currentInsightsLoaded) {
      pendingFocusFilterReset = false
    }
    publishedGeneration = generation
    publishedInsightsLoaded = publishedInsightsLoaded || currentInsightsLoaded
    val previousFilter = _uiState.value.activeFilter
    val nextFilter = when {
      focusedFilter != null -> {
        userSelectedFilter = true
        focusedFilter
      }
      nextAvailableFilters.isEmpty() -> {
        userSelectedFilter = false
        CleanupFilter.Duplicates
      }
      previousFilter !in nextAvailableFilters -> {
        userSelectedFilter = false
        nextAvailableFilters.first()
      }
      !userSelectedFilter -> nextAvailableFilters.first()
      else -> previousFilter
    }
    _uiState.update { state ->
      val nextState = state.copy(
        loaded = isLoaded,
        activeFilter = nextFilter,
        duplicateGroups = duplicateModels,
        largeFiles = largeModels,
        nowEpochMillis = nowEpochMillis,
      )
      if (nextState.imageViewerTarget != null && nextState.resolvedImageViewer == null) {
        nextState.copy(imageViewerTarget = null)
      } else {
        nextState
      }
    }
    val memberCount = duplicateModels.sumOf { it.members.size }
    logcat(LOG_TAG, LogPriority.DEBUG) {
      "Built cleanup state: groups=${duplicateModels.size}, members=$memberCount, " +
        "largeFiles=${largeModels.size}, elapsedMs=$elapsedMs"
    }
  }

  private fun projectCleanupData(
    duplicateInsights: List<Insight.Duplicate>,
    largeFiles: List<DocumentMetadata>,
    optimisticallyTrashedIds: Set<DocumentId>,
    nowEpochMillis: Long,
  ): ProjectedCleanupData {
    val duplicateMemberIds = HashSet<DocumentId>()
    for (insight in duplicateInsights) {
      for (member in insight.group.members) {
        duplicateMemberIds.add(member.id)
      }
    }
    val duplicateModels = duplicateInsights.mapNotNull { insight ->
      val remainingMembers = insight.group.members.filter { it.id !in optimisticallyTrashedIds }
      if (remainingMembers.size < 2) return@mapNotNull null
      val sortedMembers = remainingMembers.sortedWith(
        compareByDescending<DocumentMetadata> { it.id == insight.group.suggestedKeepId }
          .thenByDescending { it.lastModifiedEpochMillis }
          .thenBy { it.displayName.lowercase() },
      )
      val effectiveKeepId = sortedMembers.firstOrNull { it.id == insight.group.suggestedKeepId }?.id
        ?: sortedMembers.first().id
      val relativePaths = sortedMembers.map { it.id.relativePath }
      val locationLabels = formatDuplicateLocationLabels(relativePaths)
      val members = sortedMembers.map { meta ->
        val sourceLabel = locationLabels[meta.id.relativePath] ?: deriveSourceLabel(meta.id.relativePath)
        CleanupMemberUiModel(
          documentId = meta.id,
          displayName = meta.displayName,
          type = meta.type,
          sizeBytes = meta.sizeBytes,
          sourceLabel = sourceLabel,
          isSelectedForTrash = false,
          isSuggestedKeep = meta.id == effectiveKeepId,
          file = fileStorage.resolveFile(meta.id),
          lastModifiedEpochMillis = meta.lastModifiedEpochMillis,
          metaText = "${formatByteSize(meta.sizeBytes)} · $sourceLabel",
        )
      }
      CleanupDuplicateGroupUiModel(
        insightId = insight.id,
        kind = insight.group.kind,
        title = formatDuplicateGroupTitle(insight.group.kind, members.size),
        rationale = formatDuplicateGroupRationale(insight.group.kind, relativePaths),
        members = members,
      )
    }
    val largeModels = largeFiles
      .filter { it.id !in duplicateMemberIds && it.id !in optimisticallyTrashedIds }
      .map { meta ->
        val sourceLabel = deriveSourceLabel(meta.id.relativePath)
        val dateText = formatRelativeDate(meta.lastModifiedEpochMillis, nowEpochMillis)
        CleanupLargeFileUiModel(
          documentId = meta.id,
          displayName = meta.displayName,
          type = meta.type,
          sizeBytes = meta.sizeBytes,
          lastModifiedEpochMillis = meta.lastModifiedEpochMillis,
          sourceLabel = sourceLabel,
          isSelectedForTrash = false,
          file = fileStorage.resolveFile(meta.id),
          subtitleText = "${formatByteSize(meta.sizeBytes)} · $dateText · $sourceLabel",
        )
      }
    return ProjectedCleanupData(
      duplicateGroups = duplicateModels,
      largeFiles = largeModels,
    )
  }

  private fun setBusy(insightId: InsightId, busy: Boolean) {
    busyInsightIds = if (busy) busyInsightIds + insightId else busyInsightIds - insightId
    _uiState.update { state ->
      val idx = state.duplicateGroups.indexOfFirst { it.insightId == insightId }
      if (idx < 0) return@update state
      val existing = state.duplicateGroups[idx]
      if (existing.isBusy == busy) return@update state
      val updated = state.duplicateGroups.toMutableList()
      updated[idx] = existing.copy(isBusy = busy)
      state.copy(duplicateGroups = updated)
    }
  }

  fun setFocusInsightId(insightId: String?) {
    val current = _uiState.value
    if (insightId == current.focusInsightId) return
    pendingFocusFilterReset = insightId != null
    val updatedGroups = current.duplicateGroups.map { group ->
      val shouldHighlight = insightId != null && group.insightId.value == insightId
      if (group.isHighlighted == shouldHighlight) group else group.copy(isHighlighted = shouldHighlight)
    }
    val focusedGroup = insightId?.let { id -> updatedGroups.firstOrNull { it.insightId.value == id } }
    val hasCurrentPublishedInsights = publishedInsightsLoaded && publishedGeneration == rebuildGeneration
    val focusedFilter = if (pendingFocusFilterReset && hasCurrentPublishedInsights && focusedGroup != null) {
      focusedGroup.kind.toCleanupFilter()
    } else {
      null
    }
    if (pendingFocusFilterReset && hasCurrentPublishedInsights) {
      pendingFocusFilterReset = false
    }
    if (focusedFilter != null) {
      userSelectedFilter = true
    }
    _uiState.update { state ->
      val nextFilter = focusedFilter ?: state.activeFilter
      state.copy(
        focusInsightId = insightId,
        activeFilter = nextFilter,
        duplicateGroups = updatedGroups,
      )
    }
  }

  fun selectFilter(filter: CleanupFilter) {
    pendingFocusFilterReset = false
    userSelectedFilter = true
    _uiState.update { it.copy(activeFilter = filter) }
  }

  fun toggleDuplicateMemberForTrash(insightId: InsightId, documentId: DocumentId) {
    if (insightId in busyInsightIds) return
    val currentState = _uiState.value
    val groupIdx = currentState.duplicateGroups.indexOfFirst { it.insightId == insightId }
    if (groupIdx < 0) return
    val group = currentState.duplicateGroups[groupIdx]
    val memberIdx = group.members.indexOfFirst { it.documentId == documentId }
    if (memberIdx < 0) return
    val visibleMemberIds = group.members.mapTo(HashSet(group.members.size)) { it.documentId }
    val currentSelected = duplicateSelections[insightId].orEmpty().intersect(visibleMemberIds)
    val nextSelected = if (documentId in currentSelected) {
      currentSelected - documentId
    } else {
      currentSelected + documentId
    }
    duplicateSelections = duplicateSelections + (insightId to nextSelected)
    val updatedMembers = group.members.toMutableList()
    val targetMember = updatedMembers[memberIdx]
    updatedMembers[memberIdx] = targetMember.copy(isSelectedForTrash = documentId in nextSelected)
    val updatedGroups = currentState.duplicateGroups.toMutableList()
    updatedGroups[groupIdx] = group.copy(members = updatedMembers)
    _uiState.update { state -> state.copy(duplicateGroups = updatedGroups) }
  }

  fun toggleSelectAllVisibleDuplicates() {
    val currentState = _uiState.value
    if (!currentState.showBulkDuplicateControls) return
    val selectDefaults = !currentState.allDefaultDuplicateCopiesSelected
    val visibleIds = currentState.visibleDuplicateGroups
      .filter { it.insightId !in busyInsightIds }
      .mapTo(HashSet()) { it.insightId }
    if (visibleIds.isEmpty()) return

    val updatedSelections = duplicateSelections.toMutableMap()
    val updatedGroups = currentState.duplicateGroups.map { group ->
      if (group.insightId !in visibleIds) {
        group
      } else {
        val nextSelected = if (selectDefaults) {
          group.members.filterNot { it.isSuggestedKeep }.mapTo(HashSet()) { it.documentId }
        } else {
          emptySet()
        }
        updatedSelections[group.insightId] = nextSelected
        val nextMembers = group.members.map { member ->
          val shouldTrash = member.documentId in nextSelected
          if (member.isSelectedForTrash == shouldTrash) member else member.copy(isSelectedForTrash = shouldTrash)
        }
        group.copy(members = nextMembers)
      }
    }
    duplicateSelections = updatedSelections
    _uiState.update { state -> state.copy(duplicateGroups = updatedGroups) }
  }

  fun toggleLargeFileForTrash(documentId: DocumentId) {
    val nextSelected = if (documentId in largeFileSelections) {
      largeFileSelections - documentId
    } else {
      largeFileSelections + documentId
    }
    largeFileSelections = nextSelected
    _uiState.update { state ->
      val idx = state.largeFiles.indexOfFirst { it.documentId == documentId }
      if (idx < 0) return@update state
      val existing = state.largeFiles[idx]
      val shouldTrash = documentId in nextSelected
      if (existing.isSelectedForTrash == shouldTrash) return@update state
      val updated = state.largeFiles.toMutableList()
      updated[idx] = existing.copy(isSelectedForTrash = shouldTrash)
      state.copy(largeFiles = updated)
    }
  }

  fun tryOpenDuplicateImageViewer(insightId: InsightId, documentId: DocumentId): Boolean {
    val group = _uiState.value.duplicateGroups.firstOrNull { it.insightId == insightId } ?: return false
    val member = group.members.firstOrNull { it.documentId == documentId } ?: return false
    if (!FileVisualKind.isInlineImage(member.displayName, member.type)) return false
    _uiState.update {
      it.copy(imageViewerTarget = CleanupImageViewerTarget.DuplicateGroup(insightId, documentId))
    }
    return true
  }

  fun tryOpenLargeFileImageViewer(documentId: DocumentId): Boolean {
    val item = _uiState.value.visibleLargeFiles.firstOrNull { it.documentId == documentId } ?: return false
    if (!FileVisualKind.isInlineImage(item.displayName, item.type)) return false
    _uiState.update {
      it.copy(imageViewerTarget = CleanupImageViewerTarget.LargeFiles(documentId))
    }
    return true
  }

  fun dismissImageViewer() {
    _uiState.update { it.copy(imageViewerTarget = null) }
  }

  fun ignoreDuplicateGroup(insightId: InsightId, onResolved: (Collection<InsightId>) -> Unit = {}) {
    if (insightId in busyInsightIds) return
    setBusy(insightId, busy = true)
    viewModelScope.launch {
      try {
        appScope.async {
          insightRepository.updateStatus(insightId, InsightStatus.DISMISSED)
          onResolved(listOf(insightId))
          logcat(LOG_TAG, LogPriority.INFO) { "Dismissed duplicate insight group: id=${insightId.value}" }
        }.await()
        showMessage("Ignored duplicate group")
      } finally {
        setBusy(insightId, busy = false)
      }
    }
  }

  fun trashDuplicateGroup(insightId: InsightId, onResolved: (Collection<InsightId>) -> Unit = {}) {
    if (insightId in busyInsightIds) return
    val group = _uiState.value.duplicateGroups.firstOrNull { it.insightId == insightId } ?: return
    val selectedIds = group.members.filter { it.isSelectedForTrash }.map { it.documentId }
    if (selectedIds.isEmpty()) return

    val allMembers = latestDuplicateInsights
      .firstOrNull { it.id == insightId }
      ?.group
      ?.members
      ?.map { it.id }
      ?.toSet()
      ?: group.members.map { it.documentId }.toSet()
    executeOptimisticTrash(
      selectedIds = selectedIds,
      groupResolutionTargets = listOf(insightId to allMembers),
      onResolved = onResolved,
      logLabel = "duplicate group ${insightId.value}",
    )
  }

  fun trashSelectedDuplicates(onResolved: (Collection<InsightId>) -> Unit = {}) {
    val currentState = _uiState.value
    if (!currentState.showBulkDuplicateControls) return
    val eligibleGroups = currentState.visibleDuplicateGroups.filter { it.insightId !in busyInsightIds }
    val selectedIds = eligibleGroups
      .flatMap { group -> group.members.filter { it.isSelectedForTrash }.map { it.documentId } }
      .distinct()
    if (selectedIds.isEmpty()) return
    val targets = eligibleGroups.mapNotNull { group ->
      if (group.selectedCount == 0) {
        null
      } else {
        val allMembers = latestDuplicateInsights
          .firstOrNull { it.id == group.insightId }
          ?.group
          ?.members
          ?.map { it.id }
          ?.toSet()
          ?: group.members.map { it.documentId }.toSet()
        group.insightId to allMembers
      }
    }
    executeOptimisticTrash(
      selectedIds = selectedIds,
      groupResolutionTargets = targets,
      onResolved = onResolved,
      logLabel = "bulk duplicates (${targets.size} groups)",
    )
  }

  fun moveSelectedLargeFilesToTrash() {
    val currentState = _uiState.value
    if (currentState.selectedLargeCount == 0) return
    val selectedIds = currentState.visibleLargeFiles
      .filter { it.isSelectedForTrash }
      .map { it.documentId }
    if (selectedIds.isEmpty()) return
    executeOptimisticTrash(
      selectedIds = selectedIds,
      groupResolutionTargets = emptyList(),
      onResolved = {},
      logLabel = "large files",
    )
  }

  private fun executeOptimisticTrash(
    selectedIds: List<DocumentId>,
    groupResolutionTargets: List<Pair<InsightId, Set<DocumentId>>>,
    onResolved: (Collection<InsightId>) -> Unit,
    logLabel: String,
  ) {
    val distinctIds = selectedIds.distinct()
    if (distinctIds.isEmpty()) return
    val targetIdSet = distinctIds.toSet()
    val opId = mutationOpIds.getAndIncrement()
    val now = clockMillis()

    pendingTrashOps[opId] = targetIdSet
    optimisticallyTrashedIds = optimisticallyTrashedIds + targetIdSet
    val hadPendingRebuild = publishedGeneration != rebuildGeneration
    val optimisticGeneration = ++rebuildGeneration

    // Apply optimistic removal immediately so taps feel instant with no dimmed freeze.
    val previousState = _uiState.value
    val nextGroups = previousState.duplicateGroups.mapNotNull { group ->
      val remaining = group.members.filterNot { it.documentId in targetIdSet }
      when {
        remaining.size == group.members.size -> group
        remaining.size < 2 -> null
        else -> {
          val promotedMembers = if (remaining.none { it.isSuggestedKeep }) {
            remaining.mapIndexed { idx, member ->
              if (idx == 0) member.copy(isSuggestedKeep = true) else member
            }
          } else {
            remaining
          }
          val relativePaths = promotedMembers.map { it.documentId.relativePath }
          group.copy(
            title = formatDuplicateGroupTitle(group.kind, promotedMembers.size),
            rationale = formatDuplicateGroupRationale(group.kind, relativePaths),
            members = promotedMembers,
          )
        }
      }
    }
    val nextLarge = previousState.largeFiles.filterNot { it.documentId in targetIdSet }
    val nextAvailableFilters = computeAvailableCleanupFilters(nextGroups, nextLarge)
    val nextFilter = when {
      nextAvailableFilters.isEmpty() -> {
        userSelectedFilter = false
        CleanupFilter.Duplicates
      }
      previousState.activeFilter !in nextAvailableFilters -> {
        userSelectedFilter = false
        nextAvailableFilters.first()
      }
      else -> previousState.activeFilter
    }
    publishedGeneration = optimisticGeneration
    _uiState.update { state ->
      val nextState = state.copy(
        activeFilter = nextFilter,
        duplicateGroups = nextGroups,
        largeFiles = nextLarge,
      )
      if (nextState.imageViewerTarget != null && nextState.resolvedImageViewer == null) {
        nextState.copy(imageViewerTarget = null)
      } else {
        nextState
      }
    }
    if (hadPendingRebuild) {
      viewModelScope.launch { rebuildAndPublishState() }
    }

    viewModelScope.launch {
      val outcome = try {
        appScope.async {
          val batch = trashDocumentIds(distinctIds, now)
          val resolvedInsights = mutableListOf<InsightId>()
          val verifiedTrashed = if (groupResolutionTargets.isEmpty()) {
            batch.trashedIds
          } else {
            val diskTrashedIds = try {
              fileStorage.listTrashedDocuments().mapTo(HashSet()) { it.id }
            } catch (ce: CancellationException) {
              throw ce
            } catch (e: IOException) {
              logcat(LOG_TAG, LogPriority.WARN) { "Could not read trashed list: ${e.asLog()}" }
              emptySet()
            } catch (e: SecurityException) {
              logcat(LOG_TAG, LogPriority.WARN) { "Trash list denied: ${e.asLog()}" }
              emptySet()
            }
            diskTrashedIds + batch.trashedIds
          }
          for ((insightId, allMembers) in groupResolutionTargets) {
            val remainingCount = (allMembers - verifiedTrashed).size
            if (allMembers.size >= 2 && remainingCount <= 1) {
              insightRepository.updateStatus(insightId, InsightStatus.DONE)
              resolvedInsights.add(insightId)
            }
          }
          if (resolvedInsights.isNotEmpty()) {
            onResolved(resolvedInsights)
          }
          if (batch.trashedPairs.isNotEmpty()) {
            indexSyncTrigger.requestImmediateSync()
          }
          logcat(LOG_TAG, LogPriority.INFO) {
            "Cleanup trashed $logLabel: trashed=${batch.trashedPairs.size}, " +
              "failed=${batch.failedIds.size}, resolved=${resolvedInsights.size}"
          }
          TrashOutcome(batch.trashedPairs, batch.trashedIds, resolvedInsights, batch.failedIds)
        }.await()
      } finally {
        pendingTrashOps.remove(opId)
      }

      if (outcome.trashedIds.isNotEmpty()) {
        largeFileSelections = largeFileSelections - outcome.trashedIds
        duplicateSelections = duplicateSelections.mapValues { (_, ids) -> ids - outcome.trashedIds }
      }

      if (outcome.failedIds.isNotEmpty()) {
        val stillInFlight = HashSet<DocumentId>()
        for (ids in pendingTrashOps.values) {
          stillInFlight.addAll(ids)
        }
        val toRollback = outcome.failedIds - stillInFlight
        if (toRollback.isNotEmpty()) {
          optimisticallyTrashedIds = optimisticallyTrashedIds - toRollback
          rebuildAndPublishState()
        }
      }

      if (outcome.trashedPairs.isNotEmpty()) {
        emitSnackbar(
          CleanupSnackbarEvent.UndoTrash(
            id = snackbarIds.getAndIncrement(),
            trashedItems = outcome.trashedPairs,
            resolvedInsightIds = outcome.resolvedInsightIds,
          ),
        )
      } else if (outcome.failedIds.isNotEmpty()) {
        showMessage("Could not move selected files to Trash.")
      }
    }
  }

  private suspend fun trashDocumentIds(
    docIds: List<DocumentId>,
    nowEpochMillis: Long,
  ): TrashBatchResult {
    val trashedPairs = mutableListOf<Pair<DocumentId, String>>()
    val trashedIds = mutableSetOf<DocumentId>()
    val failedIds = mutableSetOf<DocumentId>()
    for (docId in docIds) {
      try {
        val trashed = fileStorage.trashDocument(docId, nowEpochMillis)
        trashedPairs.add(trashed.id to trashed.displayName)
        trashedIds.add(docId)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: IOException) {
        failedIds.add(docId)
        logcat(LOG_TAG, LogPriority.WARN) { "Trash failed for ${docId.relativePath}: ${e.asLog()}" }
      } catch (e: SecurityException) {
        failedIds.add(docId)
        logcat(LOG_TAG, LogPriority.WARN) { "Trash denied for ${docId.relativePath}: ${e.asLog()}" }
      }
    }
    return TrashBatchResult(trashedPairs = trashedPairs, trashedIds = trashedIds, failedIds = failedIds)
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
        if (restored.isNotEmpty()) {
          for (insightId in resolvedInsightIds) {
            insightRepository.updateStatus(insightId, InsightStatus.SEEN)
          }
          indexSyncTrigger.requestImmediateSync()
        }
        logcat(LOG_TAG, LogPriority.INFO) {
          "Undid cleanup trash: restored=${restored.size}, " +
            "reopenedInsights=${if (restored.isNotEmpty()) resolvedInsightIds.size else 0}"
        }
        restored
      }.await()
      if (restoredIds.isEmpty()) {
        showMessage("Could not restore files from Trash.")
        return@launch
      }
      optimisticallyTrashedIds = optimisticallyTrashedIds - restoredIds
      refreshLargeFilesInternal()
      val message = if (restoredIds.size < trashedItems.size) {
        "Restored ${restoredIds.size} of ${trashedItems.size} files from Trash"
      } else {
        "Restored files from Trash"
      }
      showMessage(message)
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

  private data class ProjectedCleanupData(
    val duplicateGroups: List<CleanupDuplicateGroupUiModel>,
    val largeFiles: List<CleanupLargeFileUiModel>,
  )

  private data class TrashOutcome(
    val trashedPairs: List<Pair<DocumentId, String>>,
    val trashedIds: Set<DocumentId>,
    val resolvedInsightIds: List<InsightId>,
    val failedIds: Set<DocumentId>,
  )

  private data class TrashBatchResult(
    val trashedPairs: List<Pair<DocumentId, String>>,
    val trashedIds: Set<DocumentId>,
    val failedIds: Set<DocumentId>,
  )

  private companion object {
    const val LOG_TAG = "CleanupViewModel"
  }
}
