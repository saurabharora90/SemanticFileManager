package dev.bongballe.features.cleanup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatTrashUndoMessage
import dev.bongballe.libs.base.openFileNatively
import dev.bongballe.libs.design.SfmChipRow
import dev.bongballe.libs.design.SfmDuplicateGroupCardDefaults
import dev.bongballe.libs.design.SfmEmptyStateCard
import dev.bongballe.libs.design.SfmFilterChip
import dev.bongballe.libs.design.SfmFilterChipDefaults
import dev.bongballe.libs.design.SfmGroupedCardDefaults
import dev.bongballe.libs.design.SfmImageViewerDefaults
import dev.bongballe.libs.design.SfmImageViewerDialog
import dev.bongballe.libs.design.SfmNestedScaffold
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmSnackbarHost
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.InsightId
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.launch
import dev.bongballe.libs.design.R as DesignR

@Composable
fun CleanupScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  focusInsightId: String? = null,
  onResolveInsights: (Collection<InsightId>) -> Unit = {},
  viewModel: CleanupViewModel = metroViewModel(),
) {
  val context = LocalContext.current
  val actionScope = rememberCoroutineScope()
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }

  SideEffect(focusInsightId) {
    viewModel.setFocusInsightId(focusInsightId)
  }

  val activeSnackbar = uiState.snackbarQueue.firstOrNull()
  if (activeSnackbar != null) {
    LaunchedEffect(activeSnackbar.id) {
      when (activeSnackbar) {
        is CleanupSnackbarEvent.Message -> {
          snackbarHostState.showSnackbar(message = activeSnackbar.text, duration = SnackbarDuration.Short)
        }
        is CleanupSnackbarEvent.UndoTrash -> {
          val label = formatTrashUndoMessage(
            count = activeSnackbar.trashedItems.size,
            singleItemName = activeSnackbar.trashedItems.firstOrNull()?.second,
            pluralNoun = "files",
          )
          val result = snackbarHostState.showSnackbar(
            message = label,
            actionLabel = "Undo",
            duration = SnackbarDuration.Long,
          )
          if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoTrash(activeSnackbar.trashedItems, activeSnackbar.resolvedInsightIds)
          }
        }
      }
      viewModel.consumeSnackbar(activeSnackbar.id)
    }
  }

  val openExternally: (DocumentId) -> Unit = { docId ->
    actionScope.launch {
      val opened = openFileNatively(context, viewModel.resolveFile(docId), viewModel.ioContext)
      if (!opened) {
        viewModel.showMessage("No app available to open this file.")
      }
    }
  }

  CleanupScreenContent(
    uiState = uiState,
    snackbarHostState = snackbarHostState,
    onBack = onBack,
    onSelectFilter = viewModel::selectFilter,
    onToggleDuplicateMember = viewModel::toggleDuplicateMemberForTrash,
    onToggleSelectAllDuplicates = viewModel::toggleSelectAllVisibleDuplicates,
    onTrashSelectedDuplicates = { viewModel.trashSelectedDuplicates(onResolveInsights) },
    onToggleLargeFile = viewModel::toggleLargeFileForTrash,
    onOpenDuplicateMember = { insightId, docId ->
      if (!viewModel.tryOpenDuplicateImageViewer(insightId, docId)) {
        openExternally(docId)
      }
    },
    onOpenLargeFile = { docId ->
      if (!viewModel.tryOpenLargeFileImageViewer(docId)) {
        openExternally(docId)
      }
    },
    onDismissImageViewer = viewModel::dismissImageViewer,
    onOpenExternalDocument = openExternally,
    onIgnoreDuplicateGroup = { insightId ->
      viewModel.ignoreDuplicateGroup(insightId, onResolveInsights)
    },
    onTrashDuplicateGroup = { insightId ->
      viewModel.trashDuplicateGroup(insightId, onResolveInsights)
    },
    onMoveSelectedLargeFilesToTrash = viewModel::moveSelectedLargeFilesToTrash,
    modifier = modifier,
  )
}

@Composable
internal fun CleanupScreenContent(
  uiState: CleanupUiState,
  onBack: () -> Unit,
  onSelectFilter: (CleanupFilter) -> Unit,
  onToggleDuplicateMember: (InsightId, DocumentId) -> Unit,
  onToggleLargeFile: (DocumentId) -> Unit,
  onOpenDuplicateMember: (InsightId, DocumentId) -> Unit,
  onOpenLargeFile: (DocumentId) -> Unit,
  onIgnoreDuplicateGroup: (InsightId) -> Unit,
  onTrashDuplicateGroup: (InsightId) -> Unit,
  onMoveSelectedLargeFilesToTrash: () -> Unit,
  modifier: Modifier = Modifier,
  onToggleSelectAllDuplicates: () -> Unit = {},
  onTrashSelectedDuplicates: () -> Unit = {},
  onDismissImageViewer: () -> Unit = {},
  onOpenExternalDocument: (DocumentId) -> Unit = {},
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val context = LocalContext.current
  val isPreview = LocalInspectionMode.current
  val density = LocalDensity.current
  val thumbnailSizePx = remember(density) { with(density) { 40.dp.roundToPx() } }
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }
  val listState = rememberLazyListState()
  var scrolledFocusId by rememberSaveable { mutableStateOf<String?>(null) }

  if (uiState.focusInsightId == null && scrolledFocusId != null) {
    SideEffect(Unit) { scrolledFocusId = null }
  }
  val pendingFocusId = uiState.focusInsightId?.takeIf { it != scrolledFocusId }
  val pendingFocusIndex = if (uiState.loaded && pendingFocusId != null) {
    uiState.visibleDuplicateGroups.indexOfFirst { it.insightId.value == pendingFocusId }
  } else {
    -1
  }
  if (pendingFocusId != null && pendingFocusIndex >= 0) {
    val headerCount = 1 +
      (if (uiState.showFilterChips) 1 else 0) +
      (if (uiState.showBulkDuplicateControls) 1 else 0)
    LaunchedEffect(pendingFocusId) {
      listState.animateScrollToItem(headerCount + pendingFocusIndex)
      scrolledFocusId = pendingFocusId
    }
  }

  SfmNestedScaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = colors.surface,
    contentColor = colors.onSurface,
    snackbarHost = { SfmSnackbarHost(hostState = snackbarHostState) },
    topBar = {
      Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surface,
      ) {
        SfmTopBar(
          modifier = Modifier
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
          navigationIcon = { SfmTopBarDefaults.BackButton(onClick = onBack) },
          title = { SfmTopBarDefaults.CompactTitle("Review & clean") },
        )
      }
    },
    bottomBar = {
      val showBulkDuplicatesBar = uiState.showBulkDuplicateControls && uiState.selectedDuplicateCopyCount > 0
      val showLargeFilesBar = uiState.selectedLargeCount > 0
      val liveMode = when {
        showBulkDuplicatesBar -> BottomTrashBarMode.BULK_DUPLICATES
        showLargeFilesBar -> BottomTrashBarMode.LARGE_FILES
        else -> null
      }
      val liveCount = when (liveMode) {
        BottomTrashBarMode.BULK_DUPLICATES -> uiState.selectedDuplicateCopyCount
        BottomTrashBarMode.LARGE_FILES -> uiState.selectedLargeCount
        null -> 0
      }
      val liveBytes = when (liveMode) {
        BottomTrashBarMode.BULK_DUPLICATES -> uiState.selectedDuplicateCopyBytes
        BottomTrashBarMode.LARGE_FILES -> uiState.selectedLargeBytes
        null -> 0L
      }
      val liveAllCopiesWarning = liveMode == BottomTrashBarMode.BULK_DUPLICATES && uiState.bulkHasAllCopiesSelectedGroup
      val lastSnapshot = remember { BottomTrashBarSnapshot() }
      SideEffect(liveMode, liveCount, liveBytes, liveAllCopiesWarning) {
        if (liveMode != null) {
          lastSnapshot.mode = liveMode
          lastSnapshot.count = liveCount
          lastSnapshot.bytes = liveBytes
          lastSnapshot.hasAllCopiesWarning = liveAllCopiesWarning
        }
      }
      val displayMode = liveMode ?: lastSnapshot.mode
      val displayCount = if (liveMode != null) liveCount else lastSnapshot.count
      val displayBytes = if (liveMode != null) liveBytes else lastSnapshot.bytes
      val displayAllCopiesWarning = if (liveMode != null) liveAllCopiesWarning else lastSnapshot.hasAllCopiesWarning
      val isBarVisible = uiState.loaded && !uiState.isEmpty && liveMode != null

      AnimatedVisibility(
        visible = isBarVisible,
        enter = slideInVertically(motion.defaultSpatialSpec()) { it } + fadeIn(motion.fastEffectsSpec()),
        exit = slideOutVertically(motion.defaultSpatialSpec()) { it } + fadeOut(motion.fastEffectsSpec()),
        label = "cleanupBottomTrashBar",
      ) {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          color = colors.surface,
          shadowElevation = 6.dp,
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .navigationBarsPadding()
              .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (displayMode == BottomTrashBarMode.BULK_DUPLICATES && displayAllCopiesWarning) {
              SfmDuplicateGroupCardDefaults.AllCopiesTrashNotice(
                text = "Some groups have all copies selected",
              )
            }
            val ctaLabel = when (displayMode) {
              BottomTrashBarMode.BULK_DUPLICATES -> when (displayCount) {
                1 -> "Move 1 duplicate to Trash (${formatByteSize(displayBytes)})"
                else -> "Move $displayCount duplicates to Trash (${formatByteSize(displayBytes)})"
              }
              BottomTrashBarMode.LARGE_FILES -> when (displayCount) {
                1 -> "Move 1 large file to Trash (${formatByteSize(displayBytes)})"
                else -> "Move $displayCount large files to Trash (${formatByteSize(displayBytes)})"
              }
            }
            val onCtaClick = when (displayMode) {
              BottomTrashBarMode.BULK_DUPLICATES -> onTrashSelectedDuplicates
              BottomTrashBarMode.LARGE_FILES -> onMoveSelectedLargeFilesToTrash
            }
            SfmTonalButton(
              onClick = onCtaClick,
              enabled = liveMode != null,
              containerColor = colors.tertiary,
              contentColor = colors.onTertiary,
              contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(text = ctaLabel, style = typography.labelLargeEmphasized)
            }
          }
        }
      }
    },
  ) { innerPadding ->
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(
        start = 16.dp,
        end = 16.dp,
        top = innerPadding.calculateTopPadding() + 4.dp,
        bottom = innerPadding.calculateBottomPadding() + 16.dp,
      ),
      verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
      if (!uiState.loaded) {
        // Wait for initial repository loads before rendering hero or empty state.
      } else if (uiState.isEmpty) {
        item(key = "cleanup_empty", contentType = "empty_state") {
          SfmEmptyStateCard(
            icon = {
              Icon(
                painter = painterResource(id = DesignR.drawable.ic_design_check),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(32.dp),
              )
            },
            title = {
              Text(text = "Everything looks tidy", style = typography.titleMediumEmphasized)
            },
            subtitle = {
              Text(
                text = "No duplicate copies or large untouched files were found in your local index.",
                style = typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            },
          )
        }
      } else {
        item(key = "summary_hero", contentType = "summary_hero") {
          CleanupSummaryHeroCard(
            reclaimableBytes = uiState.visibleReclaimableBytes,
            duplicateGroupCount = uiState.visibleDuplicateGroups.size,
            largeFileCount = uiState.visibleLargeFiles.size,
            modifier = Modifier.padding(bottom = 12.dp),
          )
        }

        if (uiState.showFilterChips) {
          item(key = "filter_chips", contentType = "filter_chips") {
            SfmChipRow(
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
              contentPadding = PaddingValues(0.dp),
            ) {
              uiState.availableFilters.forEach { filter ->
                key(filter.name) {
                  val chipLabel = "${filter.label} (${uiState.filterCount(filter)})"
                  val selected = uiState.activeFilter == filter
                  SfmFilterChip(
                    selected = selected,
                    onClick = { onSelectFilter(filter) },
                    label = { SfmFilterChipDefaults.Label(chipLabel, selected) },
                  )
                }
              }
            }
          }
        }

        if (uiState.showBulkDuplicateControls) {
          item(key = "bulk_duplicate_bar", contentType = "bulk_duplicate_bar") {
            BulkDuplicateSelectionBar(
              selectedCount = uiState.selectedDuplicateCopyCount,
              allDefaultSelected = uiState.allDefaultDuplicateCopiesSelected,
              hasAllCopiesWarning = uiState.bulkHasAllCopiesSelectedGroup,
              onToggleSelectAll = onToggleSelectAllDuplicates,
              modifier = Modifier
                .padding(bottom = 10.dp)
                .animateItem(
                  fadeInSpec = fadeSpec,
                  placementSpec = placementSpec,
                  fadeOutSpec = fadeSpec,
                ),
            )
          }
        }

        items(
          items = uiState.visibleDuplicateGroups,
          key = { "dup:${it.insightId.value}" },
          contentType = { "dup_group_${it.members.size.coerceAtMost(4)}" },
        ) { group ->
          CleanupDuplicateGroupCard(
            group = group,
            onToggleMember = { member -> onToggleDuplicateMember(group.insightId, member.documentId) },
            onOpenMember = { member -> onOpenDuplicateMember(group.insightId, member.documentId) },
            onIgnoreGroup = { onIgnoreDuplicateGroup(group.insightId) },
            onTrashGroup = { onTrashDuplicateGroup(group.insightId) },
            context = context,
            isPreview = isPreview,
            thumbnailSizePx = thumbnailSizePx,
            modifier = Modifier
              .padding(bottom = 12.dp)
              .animateItem(
                fadeInSpec = fadeSpec,
                placementSpec = placementSpec,
                fadeOutSpec = fadeSpec,
              ),
          )
        }

        if (uiState.visibleLargeFiles.isNotEmpty()) {
          item(key = "large_header", contentType = "section_header") {
            SfmSectionHeader(
              title = { SfmSectionHeaderDefaults.Title("Large & untouched (90+ days)") },
              modifier = Modifier
                .padding(top = 4.dp, bottom = 6.dp)
                .animateItem(
                  fadeInSpec = fadeSpec,
                  placementSpec = placementSpec,
                  fadeOutSpec = fadeSpec,
                ),
            )
          }
          itemsIndexed(
            items = uiState.visibleLargeFiles,
            key = { _, item -> "large:${item.documentId.relativePath}" },
            contentType = { _, _ -> "large_file_row" },
          ) { index, item ->
            val bottomGap = if (index < uiState.visibleLargeFiles.lastIndex) 2.dp else 0.dp
            CleanupLargeFileRow(
              item = item,
              nowEpochMillis = uiState.nowEpochMillis,
              shape = SfmGroupedCardDefaults.itemShape(index, uiState.visibleLargeFiles.size),
              onToggle = { onToggleLargeFile(item.documentId) },
              onOpen = { onOpenLargeFile(item.documentId) },
              context = context,
              isPreview = isPreview,
              thumbnailSizePx = thumbnailSizePx,
              modifier = Modifier
                .padding(bottom = bottomGap)
                .animateItem(
                  fadeInSpec = fadeSpec,
                  placementSpec = placementSpec,
                  fadeOutSpec = fadeSpec,
                ),
            )
          }
        }
      }
    }
  }

  uiState.resolvedImageViewer?.let { viewer ->
    SfmImageViewerDialog(
      items = viewer.items,
      initialKey = viewer.initialKey,
      onDismissRequest = onDismissImageViewer,
      selectedLabel = "Selected for Trash",
      unselectedLabel = "Keep",
      onToggleSelection = { item ->
        val docId = DocumentId(item.key)
        val duplicateInsightId = viewer.duplicateInsightId
        if (duplicateInsightId != null) {
          onToggleDuplicateMember(duplicateInsightId, docId)
        } else {
          onToggleLargeFile(docId)
        }
      },
      onOpenExternal = { item -> onOpenExternalDocument(DocumentId(item.key)) },
      selectionNotice = if (viewer.allSelectedForTrash) {
        { SfmImageViewerDefaults.NoticePill("All copies will move to Trash") }
      } else {
        null
      },
    )
  }
}

private enum class BottomTrashBarMode {
  BULK_DUPLICATES,
  LARGE_FILES,
}

private class BottomTrashBarSnapshot(
  var mode: BottomTrashBarMode = BottomTrashBarMode.LARGE_FILES,
  var count: Int = 0,
  var bytes: Long = 0L,
  var hasAllCopiesWarning: Boolean = false,
)
