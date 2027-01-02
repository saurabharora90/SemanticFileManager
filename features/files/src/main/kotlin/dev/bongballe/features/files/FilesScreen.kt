package dev.bongballe.features.files

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.base.formatTrashUndoMessage
import dev.bongballe.libs.base.openAddToCalendar
import dev.bongballe.libs.design.SfmChipRow
import dev.bongballe.libs.design.SfmFilterChip
import dev.bongballe.libs.design.SfmFilterChipDefaults
import dev.bongballe.libs.design.SfmImageViewerDefaults
import dev.bongballe.libs.design.SfmImageViewerDialog
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.design.SfmSnackbarHost
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.design.rememberLazyAnimatedDp
import dev.bongballe.libs.design.rememberLazyAnimatedFloat
import dev.bongballe.libs.design.rememberSfmBottomSheetState
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.InsightId
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

sealed interface PendingFilesNavigation {
  data class OpenDossier(val dossierId: String) : PendingFilesNavigation
  data object OpenDossiersLens : PendingFilesNavigation
}

@Composable
fun FilesScreen(
  contentPadding: PaddingValues,
  onOpenSettings: () -> Unit,
  onShareClean: (DocumentId) -> Unit,
  onSuppressBottomChromeChange: (Boolean) -> Unit,
  onAskAboutDossier: (String, String) -> Unit,
  onReviewReclaimable: (String?) -> Unit,
  modifier: Modifier = Modifier,
  reselectTick: Int = 0,
  pendingNavigation: PendingFilesNavigation? = null,
  onConsumePendingNavigation: () -> Unit = {},
  onResolveInsights: (Collection<InsightId>) -> Unit = {},
  viewModel: FilesViewModel = metroViewModel(),
) {
  val context = LocalContext.current
  val actionScope = rememberCoroutineScope()
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val latestOnSuppressBottomChromeChange by rememberUpdatedState(onSuppressBottomChromeChange)
  val latestOnConsumePendingNavigation by rememberUpdatedState(onConsumePendingNavigation)
  val lastReselectTick = remember { IntHolder(reselectTick) }

  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
    viewModel.refreshCurrentDate()
  }

  SideEffect(reselectTick) {
    if (reselectTick != lastReselectTick.value) {
      lastReselectTick.value = reselectTick
      viewModel.navigateToStorageRoot()
    }
  }

  if (pendingNavigation != null) {
    SideEffect(pendingNavigation) {
      when (pendingNavigation) {
        is PendingFilesNavigation.OpenDossier -> viewModel.openDossierFromExternal(pendingNavigation.dossierId)
        PendingFilesNavigation.OpenDossiersLens -> viewModel.openDossiersLens()
      }
      latestOnConsumePendingNavigation()
    }
  }

  val suppressBottomChrome = uiState.shouldSuppressBottomChrome
  SideEffect(suppressBottomChrome) {
    latestOnSuppressBottomChromeChange(suppressBottomChrome)
  }

  DisposableEffect(Unit) {
    onDispose { latestOnSuppressBottomChromeChange(false) }
  }

  val snackbarEvent = uiState.snackbarEvent
  if (snackbarEvent != null) {
    LaunchedEffect(snackbarEvent.id) {
      when (snackbarEvent) {
        is FilesSnackbarEvent.Message -> {
          snackbarHostState.showSnackbar(message = snackbarEvent.text, duration = SnackbarDuration.Short)
        }
        is FilesSnackbarEvent.UndoTrash -> {
          val label = formatTrashUndoMessage(
            count = snackbarEvent.trashedItems.size,
            singleItemName = snackbarEvent.trashedItems.firstOrNull()?.second,
            pluralNoun = "items",
          )
          val result = snackbarHostState.showSnackbar(
            message = label,
            actionLabel = "Undo",
            duration = SnackbarDuration.Long,
          )
          if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoTrash(snackbarEvent.trashedItems, snackbarEvent.resolvedInsightIds)
          }
        }
      }
      viewModel.consumeSnackbar(snackbarEvent.id)
    }
  }

  BackHandler(enabled = uiState.canHandleBack) { viewModel.navigateUp() }

  val openFileEntry: (FileEntryItem) -> Unit = { file ->
    actionScope.launch {
      if (!openFileNatively(context, file.file, viewModel.ioContext)) {
        viewModel.showMessage("No app installed to open ${file.name}")
      }
    }
  }

  val openFileOrImage: (FileEntryItem) -> Unit = { file ->
    if (!viewModel.tryOpenImageViewerForFile(file)) {
      openFileEntry(file)
    }
  }

  FilesContent(
    state = uiState,
    contentPadding = contentPadding,
    snackbarHostState = snackbarHostState,
    onOpenSettings = onOpenSettings,
    onLensSelect = viewModel::selectLens,
    onToggleViewMode = viewModel::toggleViewMode,
    onSortSelect = viewModel::setSortOrder,
    onBreadcrumbClick = viewModel::navigateToDirectory,
    onNavigateUp = { viewModel.navigateUp() },
    onFolderClick = { folder ->
      if (viewModel.uiState.value.isSelectionMode) {
        viewModel.toggleSelection(folder)
      } else {
        viewModel.navigateToDirectory(folder.file)
      }
    },
    onFileClick = { file ->
      if (viewModel.uiState.value.isSelectionMode) {
        viewModel.toggleSelection(file)
      } else {
        openFileOrImage(file)
      }
    },
    onOpenFile = openFileOrImage,
    onItemLongClick = { item ->
      if (viewModel.uiState.value.isSelectionMode) {
        viewModel.toggleSelection(item)
      } else {
        viewModel.startSelection(item)
      }
    },
    onMoreClick = viewModel::openActionSheet,
    onBadgeClick = viewModel::openInsightSheet,
    onClearSelection = viewModel::clearSelection,
    onToggleSelectAll = viewModel::selectAllVisible,
    onBatchShare = {
      val files = viewModel.uiState.value.selectedItems.filter { !it.isDirectory }.map { it.file }
      actionScope.launch {
        if (!shareFilesNatively(context, files, viewModel.ioContext)) {
          viewModel.showMessage("Could not share selected files")
        } else {
          viewModel.clearSelection()
        }
      }
    },
    onBatchMove = { viewModel.openBatchFolderPicker(FolderPickerMode.MOVE) },
    onBatchCopy = { viewModel.openBatchFolderPicker(FolderPickerMode.COPY) },
    onBatchTrash = viewModel::trashSelectedItems,
    onTypeSelect = viewModel::selectType,
    onReviewReclaimable = onReviewReclaimable,
    onDossierClick = { dossier -> viewModel.openDossier(dossier.id) },
    onDossierBack = viewModel::closeDossier,
    onDossierTogglePin = { viewModel.uiState.value.activeDossier?.let { viewModel.togglePinDossier(it.id) } },
    onDossierRenameClick = { viewModel.uiState.value.activeDossier?.let(viewModel::openRenameDossierDialog) },
    onDossierDeleteClick = { viewModel.uiState.value.activeDossier?.let(viewModel::openDeleteDossierDialog) },
    onDossierFilterSelect = viewModel::selectDossierFilter,
    onDossierAddToCalendar = { deadline ->
      if (!openAddToCalendar(context, deadline.title, deadline.dueDateIso, description = deadline.contextSnippet)) {
        viewModel.showMessage("No calendar app available")
      }
    },
    onAskAboutDossier = { viewModel.uiState.value.activeDossier?.let { onAskAboutDossier(it.id, it.name) } },
    onEmptyTrashRequest = viewModel::requestEmptyTrash,
    onRestoreTrash = viewModel::restoreTrashedDocument,
    onDismissActionSheet = viewModel::dismissActionSheet,
    onSheetShareClean = { item ->
      viewModel.dismissActionSheet()
      item.documentId?.takeIf { !item.isDirectory }?.let(onShareClean)
        ?: viewModel.showMessage("Share Clean supports files inside storage")
    },
    onSheetShare = { item ->
      viewModel.dismissActionSheet()
      actionScope.launch {
        if (!shareFileNatively(context, item.file, viewModel.ioContext)) {
          viewModel.showMessage("Could not share ${item.name}")
        }
      }
    },
    onSheetRename = viewModel::openRenameDialog,
    onSheetMove = { item -> viewModel.openFolderPicker(item, FolderPickerMode.MOVE) },
    onSheetCopy = { item -> viewModel.openFolderPicker(item, FolderPickerMode.COPY) },
    onSheetAddToDossier = viewModel::openAddToDossierSheet,
    onSheetRemoveFromDossier = viewModel::removeDocumentFromActiveDossier,
    onSheetDetails = viewModel::openDetailsDialog,
    onSheetTrash = viewModel::trashItem,
    onSheetInsightClick = viewModel::openInsightSheet,
    onDismissInsightSheet = viewModel::dismissInsightSheet,
    onInsightOpenDocument = { docId ->
      if (!viewModel.tryOpenImageViewerForActiveInsight(docId)) {
        actionScope.launch {
          val resolved = viewModel.resolveFile(docId)
          if (!openFileNatively(context, resolved, viewModel.ioContext)) {
            viewModel.showMessage("No app installed to open ${resolved.name}")
          }
        }
      }
    },
    onInsightAddToCalendar = { sheet ->
      val opened = openAddToCalendar(context, sheet.title, sheet.dueDateIso, description = sheet.contextSnippet)
      if (opened) {
        viewModel.markDeadlineAddedToCalendar(sheet.insightId, onResolveInsights)
      } else {
        viewModel.dismissInsightSheet()
        viewModel.showMessage("No calendar app available")
      }
    },
    onInsightIgnore = { insightId, kind ->
      viewModel.ignoreInsight(insightId, kind, onResolveInsights)
    },
    onInsightToggleDuplicateMember = viewModel::toggleDuplicateSheetMember,
    onInsightTrashDuplicateSelection = {
      viewModel.trashDuplicateSheetSelection(onResolveInsights)
    },
    onDismissImageViewer = viewModel::dismissImageViewer,
    onOpenExternalImage = { file ->
      actionScope.launch {
        if (!openFileNatively(context, file, viewModel.ioContext)) {
          viewModel.showMessage("No app installed to open ${file.name}")
        }
      }
    },
    onRenameConfirm = viewModel::confirmRename,
    onRenameDismiss = viewModel::dismissRenameDialog,
    onDetailsDismiss = viewModel::dismissDetailsDialog,
    onAddToExistingDossier = { dossierId, item -> viewModel.addDocumentToExistingDossier(dossierId, item) },
    onCreateDossierWithItem = { name, item -> viewModel.createDossierWithDocument(name, item) },
    onAddToDossierDismiss = viewModel::dismissAddToDossierSheet,
    onRenameDossierConfirm = viewModel::confirmRenameDossier,
    onRenameDossierDismiss = viewModel::dismissRenameDossierDialog,
    onOpenMergeDossiers = viewModel::openMergeDossiersSheet,
    onMergeDossierToggle = viewModel::toggleMergeDossierSelection,
    onMergeDossiersNameChange = viewModel::updateMergeDossiersName,
    onMergeDossiersConfirm = viewModel::confirmMergeDossiers,
    onMergeDossiersDismiss = viewModel::dismissMergeDossiersSheet,
    onDeleteDossierConfirm = viewModel::confirmDeleteDossier,
    onDeleteDossierDismiss = viewModel::dismissDeleteDossierDialog,
    onPickerNavigateUp = viewModel::navigateFolderPickerUp,
    onPickerOpenFolder = viewModel::navigateFolderPicker,
    onPickerConfirm = viewModel::confirmFolderPicker,
    onPickerDismiss = viewModel::dismissFolderPicker,
    onEmptyTrashConfirm = viewModel::confirmEmptyTrash,
    onEmptyTrashDismiss = viewModel::dismissEmptyTrash,
    modifier = modifier,
  )
}

@Composable
internal fun FilesContent(
  state: FilesUiState,
  contentPadding: PaddingValues,
  snackbarHostState: SnackbarHostState,
  onOpenSettings: () -> Unit,
  onLensSelect: (FilesLens) -> Unit,
  onToggleViewMode: () -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  onBreadcrumbClick: (File) -> Unit,
  onNavigateUp: () -> Unit,
  onFolderClick: (FileEntryItem) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  onBatchShare: () -> Unit,
  onBatchMove: () -> Unit,
  onBatchCopy: () -> Unit,
  onBatchTrash: () -> Unit,
  onTypeSelect: (FileTypeCategory?) -> Unit,
  onReviewReclaimable: (String?) -> Unit,
  onDossierClick: (DossierCardUiModel) -> Unit,
  onDossierBack: () -> Unit,
  onDossierTogglePin: () -> Unit,
  onDossierRenameClick: () -> Unit,
  onDossierFilterSelect: (DossierFilter) -> Unit,
  onDossierAddToCalendar: (DossierDeadlineUi) -> Unit,
  onAskAboutDossier: () -> Unit,
  onEmptyTrashRequest: () -> Unit,
  onRestoreTrash: (TrashedEntryItem) -> Unit,
  onDismissActionSheet: () -> Unit,
  onSheetShareClean: (FileEntryItem) -> Unit,
  onSheetShare: (FileEntryItem) -> Unit,
  onSheetRename: (FileEntryItem) -> Unit,
  onSheetMove: (FileEntryItem) -> Unit,
  onSheetCopy: (FileEntryItem) -> Unit,
  onSheetAddToDossier: (FileEntryItem) -> Unit,
  onSheetRemoveFromDossier: (FileEntryItem) -> Unit,
  onSheetDetails: (FileEntryItem) -> Unit,
  onSheetTrash: (FileEntryItem) -> Unit,
  onRenameConfirm: (FileEntryItem, String) -> Unit,
  onRenameDismiss: () -> Unit,
  onDetailsDismiss: () -> Unit,
  onAddToExistingDossier: (String, FileEntryItem) -> Unit,
  onCreateDossierWithItem: (String, FileEntryItem) -> Unit,
  onAddToDossierDismiss: () -> Unit,
  onRenameDossierConfirm: (String, String) -> Unit,
  onRenameDossierDismiss: () -> Unit,
  onPickerNavigateUp: () -> Unit,
  onPickerOpenFolder: (File) -> Unit,
  onPickerConfirm: () -> Unit,
  onPickerDismiss: () -> Unit,
  onEmptyTrashConfirm: () -> Unit,
  onEmptyTrashDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  onDossierDeleteClick: () -> Unit = {},
  onDeleteDossierConfirm: (String) -> Unit = {},
  onDeleteDossierDismiss: () -> Unit = {},
  onOpenFile: (FileEntryItem) -> Unit = {},
  onBadgeClick: (FileEntryItem) -> Unit = {},
  onSheetInsightClick: (FileEntryItem) -> Unit = {},
  onDismissInsightSheet: () -> Unit = {},
  onInsightOpenDocument: (DocumentId) -> Unit = {},
  onInsightAddToCalendar: (ActiveFileInsightSheet.Deadline) -> Unit = {},
  onInsightIgnore: (InsightId, FileBadgeKind) -> Unit = { _, _ -> },
  onInsightToggleDuplicateMember: (DocumentId) -> Unit = {},
  onInsightTrashDuplicateSelection: () -> Unit = {},
  onDismissImageViewer: () -> Unit = {},
  onOpenExternalImage: (File) -> Unit = {},
  onOpenMergeDossiers: (String?) -> Unit = {},
  onMergeDossierToggle: (String) -> Unit = {},
  onMergeDossiersNameChange: (String) -> Unit = {},
  onMergeDossiersConfirm: () -> Unit = {},
  onMergeDossiersDismiss: () -> Unit = {},
) {
  val activeDossier = state.activeDossier
  val allVisibleSelected = if (!state.isSelectionMode) {
    false
  } else {
    remember(
      state.activeLens,
      state.folders,
      state.files,
      state.selectedType,
      state.typeFiles,
      activeDossier,
      state.activeDossierFilter,
      state.selectedPaths,
    ) {
      val visible = state.visibleSelectableItems
      visible.isNotEmpty() && visible.all { it.relativePath in state.selectedPaths }
    }
  }
  val motion = MaterialTheme.motionScheme
  val dossiersListState = rememberLazyListState()
  val typesSummaryListState = rememberLazyListState()
  val typeFilesListState = rememberLazyListState()
  val typeFilesGridState = rememberLazyGridState()
  val trashListState = rememberLazyListState()
  val folderListStates = remember { mutableMapOf<String, LazyListState>() }
  val folderGridStates = remember { mutableMapOf<String, LazyGridState>() }

  Box(modifier = modifier.fillMaxSize()) {
    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
      val dossierTransition = updateTransition(
        targetState = activeDossier?.id,
        label = "dossierDetailTransition",
      )
      dossierTransition.AnimatedContent(
        transitionSpec = {
          fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
        },
      ) { targetDossierId ->
        if (targetDossierId != null) {
          val liveDossier = activeDossier?.takeIf { it.id == targetDossierId }
          val snapshot = remember(targetDossierId) { DossierSnapshotHolder(liveDossier) }
          val dossier = liveDossier ?: snapshot.dossier
          if (liveDossier != null) {
            SideEffect { snapshot.dossier = liveDossier }
          }
          if (dossier != null) {
            DossierDetailContent(
              dossier = dossier,
              activeFilter = state.activeDossierFilter,
              selectedPaths = state.selectedPaths,
              isSelectionMode = state.isSelectionMode,
              allVisibleSelected = allVisibleSelected,
              nowEpochMillis = state.nowEpochMillis,
              contentPadding = contentPadding,
              onBack = onDossierBack,
              onTogglePin = onDossierTogglePin,
              onRenameClick = onDossierRenameClick,
              onDeleteClick = onDossierDeleteClick,
              onFilterSelect = onDossierFilterSelect,
              onAddToCalendar = onDossierAddToCalendar,
              onFileClick = onFileClick,
              onOpenFile = onOpenFile,
              onFileLongClick = onItemLongClick,
              onMoreClick = onMoreClick,
              onBadgeClick = onBadgeClick,
              onClearSelection = onClearSelection,
              onToggleSelectAll = onToggleSelectAll,
              onAskAboutDossier = onAskAboutDossier,
              canMerge = state.canMergeDossiers,
              onMergeClick = { onOpenMergeDossiers(dossier.id) },
              sharedTransitionScope = this@SharedTransitionLayout,
              animatedVisibilityScope = this@AnimatedContent,
            )
          }
        } else {
          val returningDossierId = if (dossierTransition.targetState == null) {
            dossierTransition.currentState
          } else {
            null
          }
          FilesMainColumn(
            state = state,
            allVisibleSelected = allVisibleSelected,
            contentPadding = contentPadding,
            dossiersListState = dossiersListState,
            typesSummaryListState = typesSummaryListState,
            typeFilesListState = typeFilesListState,
            typeFilesGridState = typeFilesGridState,
            trashListState = trashListState,
            folderListStateFor = { path -> folderListStates.getOrPut(path) { LazyListState() } },
            folderGridStateFor = { path -> folderGridStates.getOrPut(path) { LazyGridState() } },
            onOpenSettings = onOpenSettings,
            onLensSelect = onLensSelect,
            onToggleViewMode = onToggleViewMode,
            onSortSelect = onSortSelect,
            onBreadcrumbClick = onBreadcrumbClick,
            onNavigateUp = onNavigateUp,
            onFolderClick = onFolderClick,
            onFileClick = onFileClick,
            onOpenFile = onOpenFile,
            onItemLongClick = onItemLongClick,
            onMoreClick = onMoreClick,
            onBadgeClick = onBadgeClick,
            onClearSelection = onClearSelection,
            onToggleSelectAll = onToggleSelectAll,
            onTypeSelect = onTypeSelect,
            onDossierClick = onDossierClick,
            onMergeDossiersClick = { onOpenMergeDossiers(null) },
            onEmptyTrashRequest = onEmptyTrashRequest,
            onRestoreTrash = onRestoreTrash,
            sharedTransitionScope = this@SharedTransitionLayout,
            animatedVisibilityScope = this@AnimatedContent,
            returningDossierId = returningDossierId,
          )
        }
      }
    }

    CapturedAnimatedVisibility(
      visible = state.isSelectionMode,
      enter = fadeIn(motion.fastEffectsSpec()) +
        slideInVertically(motion.defaultSpatialSpec()) { it } +
        scaleIn(motion.defaultSpatialSpec(), initialScale = 0.92f),
      exit = fadeOut(motion.fastEffectsSpec()) +
        slideOutVertically(motion.fastSpatialSpec()) { it } +
        scaleOut(motion.fastSpatialSpec(), targetScale = 0.92f),
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = contentPadding.calculateBottomPadding() + 14.dp),
      label = "multiSelectToolbar",
    ) {
      MultiSelectFloatingToolbar(
        hasSelectedFiles = state.hasSelectedFiles,
        canTrashSelected = state.hasTrashableSelection,
        onShareClick = onBatchShare,
        onMoveClick = onBatchMove,
        onCopyClick = onBatchCopy,
        onTrashClick = onBatchTrash,
      )
    }

    val snackbarExtraOffset = rememberLazyAnimatedDp(
      targetValue = if (state.isSelectionMode) 80.dp else 0.dp,
      animationSpec = motion.defaultSpatialSpec(),
    )
    SfmSnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(
          bottom = contentPadding.calculateBottomPadding() + 8.dp,
          start = 16.dp,
          end = 16.dp,
        )
        .offset { IntOffset(x = 0, y = -snackbarExtraOffset.value.roundToPx()) },
    )
  }

  FilesModalHosts(
    state = state,
    onDismissActionSheet = onDismissActionSheet,
    onSheetShareClean = onSheetShareClean,
    onSheetShare = onSheetShare,
    onSheetRename = onSheetRename,
    onSheetMove = onSheetMove,
    onSheetCopy = onSheetCopy,
    onSheetAddToDossier = onSheetAddToDossier,
    onSheetRemoveFromDossier = onSheetRemoveFromDossier,
    onSheetDetails = onSheetDetails,
    onSheetTrash = onSheetTrash,
    onSheetInsightClick = onSheetInsightClick,
    onDismissInsightSheet = onDismissInsightSheet,
    onInsightOpenDocument = onInsightOpenDocument,
    onInsightAddToCalendar = onInsightAddToCalendar,
    onInsightIgnore = onInsightIgnore,
    onInsightToggleDuplicateMember = onInsightToggleDuplicateMember,
    onInsightTrashDuplicateSelection = onInsightTrashDuplicateSelection,
    onDismissImageViewer = onDismissImageViewer,
    onOpenExternalImage = onOpenExternalImage,
    onReviewReclaimable = onReviewReclaimable,
    onRenameConfirm = onRenameConfirm,
    onRenameDismiss = onRenameDismiss,
    onDetailsDismiss = onDetailsDismiss,
    onAddToExistingDossier = onAddToExistingDossier,
    onCreateDossierWithItem = onCreateDossierWithItem,
    onAddToDossierDismiss = onAddToDossierDismiss,
    onRenameDossierConfirm = onRenameDossierConfirm,
    onRenameDossierDismiss = onRenameDossierDismiss,
    onMergeDossierToggle = onMergeDossierToggle,
    onMergeDossiersNameChange = onMergeDossiersNameChange,
    onMergeDossiersConfirm = onMergeDossiersConfirm,
    onMergeDossiersDismiss = onMergeDossiersDismiss,
    onDeleteDossierConfirm = onDeleteDossierConfirm,
    onDeleteDossierDismiss = onDeleteDossierDismiss,
    onPickerNavigateUp = onPickerNavigateUp,
    onPickerOpenFolder = onPickerOpenFolder,
    onPickerConfirm = onPickerConfirm,
    onPickerDismiss = onPickerDismiss,
    onEmptyTrashConfirm = onEmptyTrashConfirm,
    onEmptyTrashDismiss = onEmptyTrashDismiss,
  )
}

private data class FolderPageKey(val path: String, val depth: Int)

private class FolderPageSnapshotHolder(var folders: List<FileEntryItem>, var files: List<FileEntryItem>)

private class DossierSnapshotHolder(var dossier: DossierCardUiModel?)

private class IntHolder(var value: Int)

private class HeaderResetKeyHolder(
  var isSelectionMode: Boolean,
  var activeLens: FilesLens,
  var currentPath: String,
  var selectedType: FileTypeCategory?,
  var viewMode: FilesViewMode,
)

private enum class FilesTopBarMode {
  TOP_LEVEL,
  SUBFOLDER,
  SELECTION,
}

@Stable
private class CollapsibleHeaderState(
  private val canCollapse: () -> Boolean,
  private val snapSpec: AnimationSpec<Float>,
) {
  var heightLimitPx: Float = 0f
  var offsetPx by mutableFloatStateOf(0f)

  val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
      if (heightLimitPx <= 0f) return Offset.Zero
      val delta = available.y
      if (delta < 0f && !canCollapse()) return Offset.Zero
      if (delta > 0f && offsetPx >= 0f) return Offset.Zero
      if (delta < 0f && offsetPx <= -heightLimitPx) return Offset.Zero
      val previous = offsetPx
      val updated = (previous + delta).coerceIn(-heightLimitPx, 0f)
      offsetPx = updated
      return Offset(x = 0f, y = updated - previous)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
      if (heightLimitPx <= 0f || !canCollapse()) return Velocity.Zero
      val current = offsetPx
      if (current <= -heightLimitPx || current >= 0f) return Velocity.Zero
      val target = if (current < -heightLimitPx / 2f) -heightLimitPx else 0f
      animate(
        initialValue = current,
        targetValue = target,
        animationSpec = snapSpec,
      ) { value, _ ->
        offsetPx = value.coerceIn(-heightLimitPx, 0f)
      }
      return Velocity.Zero
    }
  }

  fun reset() {
    offsetPx = 0f
  }
}

@Composable
private fun rememberCollapsibleHeaderState(
  canCollapse: () -> Boolean,
  snapSpec: AnimationSpec<Float>,
): CollapsibleHeaderState {
  val latestCanCollapse by rememberUpdatedState(canCollapse)
  val latestSnapSpec by rememberUpdatedState(snapSpec)
  return remember {
    CollapsibleHeaderState(
      canCollapse = { latestCanCollapse() },
      snapSpec = latestSnapSpec,
    )
  }
}

@Composable
private fun FilesMainColumn(
  state: FilesUiState,
  allVisibleSelected: Boolean,
  contentPadding: PaddingValues,
  dossiersListState: LazyListState,
  typesSummaryListState: LazyListState,
  typeFilesListState: LazyListState,
  typeFilesGridState: LazyGridState,
  trashListState: LazyListState,
  folderListStateFor: (String) -> LazyListState,
  folderGridStateFor: (String) -> LazyGridState,
  onOpenSettings: () -> Unit,
  onLensSelect: (FilesLens) -> Unit,
  onToggleViewMode: () -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  onBreadcrumbClick: (File) -> Unit,
  onNavigateUp: () -> Unit,
  onFolderClick: (FileEntryItem) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onOpenFile: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  onTypeSelect: (FileTypeCategory?) -> Unit,
  onDossierClick: (DossierCardUiModel) -> Unit,
  onMergeDossiersClick: () -> Unit,
  onEmptyTrashRequest: () -> Unit,
  onRestoreTrash: (TrashedEntryItem) -> Unit,
  onBadgeClick: (FileEntryItem) -> Unit = {},
  sharedTransitionScope: SharedTransitionScope? = null,
  animatedVisibilityScope: AnimatedVisibilityScope? = null,
  returningDossierId: String? = null,
) {
  val motion = MaterialTheme.motionScheme
  val listBottomPadding = if (state.isSelectionMode) {
    PaddingValues(bottom = contentPadding.calculateBottomPadding() + 88.dp)
  } else {
    contentPadding
  }
  val currentPath = state.currentDirectory?.path.orEmpty()
  val isGridMode = state.viewMode == FilesViewMode.GRID
  val activeFolderScrollState: ScrollableState = if (isGridMode) {
    remember(currentPath) { folderGridStateFor(currentPath) }
  } else {
    remember(currentPath) { folderListStateFor(currentPath) }
  }
  val activeScrollState: ScrollableState = when (state.activeLens) {
    FilesLens.FOLDERS -> activeFolderScrollState
    FilesLens.DOSSIERS -> dossiersListState
    FilesLens.TYPES -> when {
      state.selectedType == null -> typesSummaryListState
      isGridMode -> typeFilesGridState
      else -> typeFilesListState
    }
    FilesLens.TRASH -> trashListState
  }
  val latestActiveScrollState by rememberUpdatedState(activeScrollState)
  val latestSelectionMode by rememberUpdatedState(state.isSelectionMode)
  val headerState = rememberCollapsibleHeaderState(
    canCollapse = {
      !latestSelectionMode && (latestActiveScrollState.canScrollForward || latestActiveScrollState.canScrollBackward)
    },
    snapSpec = motion.fastSpatialSpec(),
  )
  val topBarMode = when {
    state.isSelectionMode -> FilesTopBarMode.SELECTION
    state.isSubfolderFocus -> FilesTopBarMode.SUBFOLDER
    else -> FilesTopBarMode.TOP_LEVEL
  }

  val lastHeaderResetKey = remember {
    HeaderResetKeyHolder(
      isSelectionMode = state.isSelectionMode,
      activeLens = state.activeLens,
      currentPath = currentPath,
      selectedType = state.selectedType,
      viewMode = state.viewMode,
    )
  }
  SideEffect {
    if (
      lastHeaderResetKey.isSelectionMode != state.isSelectionMode ||
      lastHeaderResetKey.activeLens != state.activeLens ||
      lastHeaderResetKey.currentPath != currentPath ||
      lastHeaderResetKey.selectedType != state.selectedType ||
      lastHeaderResetKey.viewMode != state.viewMode
    ) {
      lastHeaderResetKey.isSelectionMode = state.isSelectionMode
      lastHeaderResetKey.activeLens = state.activeLens
      lastHeaderResetKey.currentPath = currentPath
      lastHeaderResetKey.selectedType = state.selectedType
      lastHeaderResetKey.viewMode = state.viewMode
      headerState.reset()
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(top = contentPadding.calculateTopPadding())
      .nestedScroll(headerState.nestedScrollConnection),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .clipToBounds()
        .layout { measurable, constraints ->
          val placeable = measurable.measure(constraints)
          val fullHeight = placeable.height
          headerState.heightLimitPx = fullHeight.toFloat()
          val clampedOffset = headerState.offsetPx.coerceIn(-fullHeight.toFloat(), 0f)
          val visibleHeight = (fullHeight + clampedOffset.roundToInt()).coerceIn(0, fullHeight)
          layout(placeable.width, visibleHeight) {
            placeable.placeRelative(x = 0, y = clampedOffset.roundToInt())
          }
        }
        .graphicsLayer {
          val limit = headerState.heightLimitPx
          alpha = if (limit > 0f) (1f + headerState.offsetPx / (limit * 0.85f)).coerceIn(0f, 1f) else 1f
        },
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        AnimatedContent(
          targetState = topBarMode,
          transitionSpec = {
            (
              fadeIn(motion.fastEffectsSpec()) +
                slideInVertically(motion.fastSpatialSpec()) { -it / 4 }
              ) togetherWith (
              fadeOut(motion.fastEffectsSpec()) +
                slideOutVertically(motion.fastSpatialSpec()) { -it / 4 }
              ) using SizeTransform(clip = false)
          },
          label = "filesHeaderSwap",
        ) { mode ->
          when (mode) {
            FilesTopBarMode.SELECTION -> {
              val singleSelected = state.singleSelectedItem
              SelectionTopBar(
                selectedCount = state.selectedPaths.size,
                allVisibleSelected = allVisibleSelected,
                onClearSelection = onClearSelection,
                onToggleSelectAll = onToggleSelectAll,
                modifier = Modifier.padding(
                  start = 16.dp,
                  end = 16.dp,
                  top = if (state.isSubfolderFocus) 10.dp else 12.dp,
                ),
                onMoreClick = singleSelected?.let { item -> { onMoreClick(item) } },
                moreContentDescription = singleSelected?.let { "More actions for ${it.name}" } ?: "More actions",
              )
            }
            FilesTopBarMode.SUBFOLDER -> {
              SubfolderTopBar(
                title = state.currentDirectory?.name.orEmpty(),
                viewMode = state.viewMode,
                sortOrder = state.sortOrder,
                onBack = onNavigateUp,
                onToggleViewMode = onToggleViewMode,
                onSortSelect = onSortSelect,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
              )
            }
            FilesTopBarMode.TOP_LEVEL -> {
              FilesHeaderRow(
                viewMode = state.viewMode,
                showViewToggle = state.supportsViewToggle,
                onToggleViewMode = onToggleViewMode,
                onOpenSettings = onOpenSettings,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
              )
            }
          }
        }
        if (!state.isSubfolderFocus) {
          val lensAlpha = rememberLazyAnimatedFloat(
            targetValue = if (state.isSelectionMode) 0.45f else 1f,
            animationSpec = motion.fastEffectsSpec(),
          )
          Spacer(modifier = Modifier.height(10.dp))
          LensChipRow(
            activeLens = state.activeLens,
            onLensSelect = onLensSelect,
            enabled = !state.isSelectionMode,
            modifier = Modifier.graphicsLayer { alpha = lensAlpha.value },
          )
        }
        Spacer(modifier = Modifier.height(10.dp))
      }
    }

    AnimatedContent(
      targetState = state.activeLens,
      transitionSpec = {
        val direction = targetState.ordinal.compareTo(initialState.ordinal)
        (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { direction * it / 8 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { -direction * it / 8 }
          )
      },
      modifier = Modifier.weight(1f),
      label = "filesLensTransition",
    ) { lens ->
      when (lens) {
        FilesLens.FOLDERS -> {
          val folderPage = FolderPageKey(
            path = currentPath,
            depth = state.breadcrumbs.size.coerceAtLeast(1),
          )
          Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            BreadcrumbPillBar(
              breadcrumbs = state.breadcrumbs,
              onBreadcrumbClick = onBreadcrumbClick,
            )
            AnimatedContent(
              targetState = folderPage,
              contentKey = { it.path },
              transitionSpec = {
                val drillingIn = targetState.depth > initialState.depth
                val goingBack = targetState.depth < initialState.depth
                when {
                  drillingIn -> (
                    fadeIn(motion.defaultEffectsSpec()) +
                      slideInHorizontally(motion.defaultSpatialSpec()) { it / 5 }
                    ) togetherWith (
                    fadeOut(motion.fastEffectsSpec()) +
                      slideOutHorizontally(motion.defaultSpatialSpec()) { -it / 5 }
                    )
                  goingBack -> (
                    fadeIn(motion.defaultEffectsSpec()) +
                      slideInHorizontally(motion.defaultSpatialSpec()) { -it / 5 }
                    ) togetherWith (
                    fadeOut(motion.fastEffectsSpec()) +
                      slideOutHorizontally(motion.defaultSpatialSpec()) { it / 5 }
                    )
                  else -> fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                }
              },
              modifier = Modifier.weight(1f),
              label = "foldersDrilldown",
            ) { page ->
              val isCurrentPage = page.path == currentPath
              val snapshot = remember(page.path) {
                FolderPageSnapshotHolder(folders = state.folders, files = state.files)
              }
              val pageFolders = if (isCurrentPage) state.folders else snapshot.folders
              val pageFiles = if (isCurrentPage) state.files else snapshot.files
              if (isCurrentPage) {
                SideEffect {
                  snapshot.folders = state.folders
                  snapshot.files = state.files
                }
              }
              val listState = remember(page.path) { folderListStateFor(page.path) }
              val gridState = remember(page.path) { folderGridStateFor(page.path) }
              FoldersLensList(
                folders = pageFolders,
                files = pageFiles,
                viewMode = state.viewMode,
                sortOrder = state.sortOrder,
                selectedPaths = state.selectedPaths,
                isSelectionMode = state.isSelectionMode,
                nowEpochMillis = state.nowEpochMillis,
                bottomContentPadding = listBottomPadding,
                storageSummary = state.storageSummary.takeIf { page.depth <= 1 },
                showSortSelector = !state.isSubfolderFocus,
                onFolderClick = onFolderClick,
                onFileClick = onFileClick,
                onOpenFile = onOpenFile,
                onItemLongClick = onItemLongClick,
                onMoreClick = onMoreClick,
                onBadgeClick = onBadgeClick,
                onSortSelect = onSortSelect,
                listState = listState,
                gridState = gridState,
                isLoading = state.isLoading,
                modifier = Modifier.fillMaxSize(),
              )
            }
          }
        }
        FilesLens.DOSSIERS -> {
          DossiersLensContent(
            dossiers = state.dossiers,
            bottomContentPadding = listBottomPadding,
            onDossierClick = onDossierClick,
            onMergeClick = onMergeDossiersClick,
            listState = dossiersListState,
            indexProgress = state.indexProgress,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
            returningDossierId = returningDossierId,
            modifier = Modifier.fillMaxSize(),
          )
        }
        FilesLens.TYPES -> {
          TypesLensSection(
            state = state,
            contentPadding = listBottomPadding,
            summaryListState = typesSummaryListState,
            filesListState = typeFilesListState,
            filesGridState = typeFilesGridState,
            onTypeSelect = onTypeSelect,
            onFileClick = onFileClick,
            onOpenFile = onOpenFile,
            onItemLongClick = onItemLongClick,
            onMoreClick = onMoreClick,
            onBadgeClick = onBadgeClick,
            onSortSelect = onSortSelect,
            modifier = Modifier.fillMaxSize(),
          )
        }
        FilesLens.TRASH -> {
          TrashLensList(
            trashedItems = state.trashedItems,
            nowEpochMillis = state.nowEpochMillis,
            bottomContentPadding = listBottomPadding,
            onEmptyTrashClick = onEmptyTrashRequest,
            onRestoreClick = onRestoreTrash,
            listState = trashListState,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberSheetDismissRunner(
  key: Any?,
  sheetState: SheetState,
): (() -> Unit) -> Unit {
  val scope = rememberCoroutineScope()
  var isDismissing by remember(key) { mutableStateOf(false) }
  return remember(key, sheetState, scope) {
    { afterHide ->
      if (!isDismissing) {
        isDismissing = true
        scope.launch {
          sheetState.hide()
          afterHide()
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilesModalHosts(
  state: FilesUiState,
  onDismissActionSheet: () -> Unit,
  onSheetShareClean: (FileEntryItem) -> Unit,
  onSheetShare: (FileEntryItem) -> Unit,
  onSheetRename: (FileEntryItem) -> Unit,
  onSheetMove: (FileEntryItem) -> Unit,
  onSheetCopy: (FileEntryItem) -> Unit,
  onSheetAddToDossier: (FileEntryItem) -> Unit,
  onSheetRemoveFromDossier: (FileEntryItem) -> Unit,
  onSheetDetails: (FileEntryItem) -> Unit,
  onSheetTrash: (FileEntryItem) -> Unit,
  onSheetInsightClick: (FileEntryItem) -> Unit,
  onDismissInsightSheet: () -> Unit,
  onInsightOpenDocument: (DocumentId) -> Unit,
  onInsightAddToCalendar: (ActiveFileInsightSheet.Deadline) -> Unit,
  onInsightIgnore: (InsightId, FileBadgeKind) -> Unit,
  onInsightToggleDuplicateMember: (DocumentId) -> Unit,
  onInsightTrashDuplicateSelection: () -> Unit,
  onReviewReclaimable: (String?) -> Unit,
  onRenameConfirm: (FileEntryItem, String) -> Unit,
  onRenameDismiss: () -> Unit,
  onDetailsDismiss: () -> Unit,
  onAddToExistingDossier: (String, FileEntryItem) -> Unit,
  onCreateDossierWithItem: (String, FileEntryItem) -> Unit,
  onAddToDossierDismiss: () -> Unit,
  onRenameDossierConfirm: (String, String) -> Unit,
  onRenameDossierDismiss: () -> Unit,
  onMergeDossierToggle: (String) -> Unit,
  onMergeDossiersNameChange: (String) -> Unit,
  onMergeDossiersConfirm: () -> Unit,
  onMergeDossiersDismiss: () -> Unit,
  onDeleteDossierConfirm: (String) -> Unit,
  onDeleteDossierDismiss: () -> Unit,
  onPickerNavigateUp: () -> Unit,
  onPickerOpenFolder: (File) -> Unit,
  onPickerConfirm: () -> Unit,
  onPickerDismiss: () -> Unit,
  onEmptyTrashConfirm: () -> Unit,
  onEmptyTrashDismiss: () -> Unit,
  onDismissImageViewer: () -> Unit = {},
  onOpenExternalImage: (File) -> Unit = {},
) {
  state.actionSheetItem?.let { item ->
    val sheetState = rememberSfmBottomSheetState()
    val dismissThen = rememberSheetDismissRunner(item.relativePath, sheetState)
    SfmModalBottomSheet(onDismissRequest = onDismissActionSheet, sheetState = sheetState) {
      FileActionSheetContent(
        item = item,
        nowEpochMillis = state.nowEpochMillis,
        onShareCleanClick = { dismissThen { onSheetShareClean(item) } },
        onShareClick = { dismissThen { onSheetShare(item) } },
        onRenameClick = { dismissThen { onSheetRename(item) } },
        onMoveClick = { dismissThen { onSheetMove(item) } },
        onCopyClick = { dismissThen { onSheetCopy(item) } },
        onAddToDossierClick = { dismissThen { onSheetAddToDossier(item) } },
        onDetailsClick = { dismissThen { onSheetDetails(item) } },
        onTrashClick = { dismissThen { onSheetTrash(item) } },
        onRemoveFromDossierClick = if (state.activeDossier != null) {
          { dismissThen { onSheetRemoveFromDossier(item) } }
        } else {
          null
        },
        onBadgeInsightClick = if (item.badge != null) {
          { dismissThen { onSheetInsightClick(item) } }
        } else {
          null
        },
      )
    }
  }

  state.activeInsightSheet?.let { sheet ->
    val sheetState = rememberSfmBottomSheetState()
    val dismissThen = rememberSheetDismissRunner(sheet.insightId.value, sheetState)
    SfmModalBottomSheet(onDismissRequest = onDismissInsightSheet, sheetState = sheetState) {
      when (sheet) {
        is ActiveFileInsightSheet.Deadline -> FileDeadlineInsightSheetContent(
          sheet = sheet,
          onOpenFile = { onInsightOpenDocument(sheet.documentId) },
          onAddToCalendar = { dismissThen { onInsightAddToCalendar(sheet) } },
          onIgnore = { dismissThen { onInsightIgnore(sheet.insightId, FileBadgeKind.DEADLINE) } },
        )
        is ActiveFileInsightSheet.Duplicate -> FileDuplicateInsightSheetContent(
          sheet = sheet,
          onToggleMember = onInsightToggleDuplicateMember,
          onOpenMember = onInsightOpenDocument,
          onIgnore = { dismissThen { onInsightIgnore(sheet.insightId, FileBadgeKind.DUPLICATE) } },
          onMoveSelectedToTrash = { dismissThen(onInsightTrashDuplicateSelection) },
          onOpenReviewAndClean = {
            dismissThen {
              onDismissInsightSheet()
              onReviewReclaimable(sheet.insightId.value)
            }
          },
        )
      }
    }
  }

  state.folderPicker?.let { picker ->
    val sheetState = rememberSfmBottomSheetState()
    val dismissThen = rememberSheetDismissRunner(
      picker.mode to picker.sources.map { it.relativePath },
      sheetState,
    )
    SfmModalBottomSheet(onDismissRequest = onPickerDismiss, sheetState = sheetState) {
      FolderPickerSheetContent(
        picker = picker,
        onNavigateUp = onPickerNavigateUp,
        onOpenFolder = onPickerOpenFolder,
        onConfirm = { dismissThen(onPickerConfirm) },
        onDismiss = { dismissThen(onPickerDismiss) },
      )
    }
  }

  state.addToDossierTarget?.let { target ->
    val sheetState = rememberSfmBottomSheetState()
    val dismissThen = rememberSheetDismissRunner(target.relativePath, sheetState)
    SfmModalBottomSheet(onDismissRequest = onAddToDossierDismiss, sheetState = sheetState) {
      AddToDossierSheetContent(
        item = target,
        dossiers = state.dossiers,
        onAddToExisting = { dossierId -> dismissThen { onAddToExistingDossier(dossierId, target) } },
        onCreateNew = { name -> dismissThen { onCreateDossierWithItem(name, target) } },
        onDismiss = { dismissThen(onAddToDossierDismiss) },
      )
    }
  }

  state.mergeDossiers?.let { mergeState ->
    val sheetState = rememberSfmBottomSheetState()
    val dismissThen = rememberSheetDismissRunner(Unit, sheetState)
    SfmModalBottomSheet(onDismissRequest = onMergeDossiersDismiss, sheetState = sheetState) {
      MergeDossiersSheetContent(
        dossiers = state.dossiers,
        mergeState = mergeState,
        onToggleDossier = onMergeDossierToggle,
        onTargetNameChange = onMergeDossiersNameChange,
        onConfirm = { dismissThen(onMergeDossiersConfirm) },
        onDismiss = { dismissThen(onMergeDossiersDismiss) },
      )
    }
  }

  state.renameTarget?.let { target ->
    RenameFileDialog(target = target, onConfirm = { onRenameConfirm(target, it) }, onDismiss = onRenameDismiss)
  }
  state.renameDossierTarget?.let { dossier ->
    RenameDossierDialog(
      dossier = dossier,
      onConfirm = { onRenameDossierConfirm(dossier.id, it) },
      onDismiss = onRenameDossierDismiss,
    )
  }
  state.deleteDossierTarget?.let { dossier ->
    DeleteDossierConfirmDialog(
      dossier = dossier,
      onConfirm = { onDeleteDossierConfirm(dossier.id) },
      onDismiss = onDeleteDossierDismiss,
    )
  }
  state.detailsTarget?.let { target ->
    FileDetailsDialog(target = target, nowEpochMillis = state.nowEpochMillis, onDismiss = onDetailsDismiss)
  }
  if (state.showEmptyTrashDialog) {
    EmptyTrashConfirmDialog(
      itemCount = state.trashedItems.size,
      totalBytes = state.totalTrashBytes,
      onConfirm = onEmptyTrashConfirm,
      onDismiss = onEmptyTrashDismiss,
    )
  }

  state.resolvedImageViewer?.let { viewer ->
    val subtitleFormatter = remember(viewer.formatSubtitlesLazily, state.nowEpochMillis) {
      if (viewer.formatSubtitlesLazily) {
        { item: SfmImageViewerItem -> formatFilesViewerSubtitle(item, state.nowEpochMillis) }
      } else {
        { item: SfmImageViewerItem -> item.subtitle }
      }
    }
    SfmImageViewerDialog(
      items = viewer.items,
      initialKey = viewer.initialKey,
      onDismissRequest = onDismissImageViewer,
      subtitleFormatter = subtitleFormatter,
      selectedLabel = "Selected for Trash",
      unselectedLabel = "Keep",
      onToggleSelection = if (viewer.isDuplicateSheet) {
        { item -> onInsightToggleDuplicateMember(DocumentId(item.key)) }
      } else {
        null
      },
      onOpenExternal = { item -> item.file?.let(onOpenExternalImage) },
      selectionNotice = if (viewer.allSelectedForTrash) {
        { SfmImageViewerDefaults.NoticePill("All copies will move to Trash") }
      } else {
        null
      },
    )
  }
}

@Composable
private fun FilesHeaderRow(
  viewMode: FilesViewMode,
  showViewToggle: Boolean,
  onToggleViewMode: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val motion = MaterialTheme.motionScheme
  SfmTopBar(
    modifier = modifier,
    title = { SfmTopBarDefaults.Title("Files") },
    actions = {
      SfmTopBarDefaults.ActionPill {
        CapturedAnimatedVisibility(
          visible = showViewToggle,
          enter = fadeIn(motion.fastEffectsSpec()) + expandHorizontally(motion.fastSpatialSpec()),
          exit = fadeOut(motion.fastEffectsSpec()) + shrinkHorizontally(motion.fastSpatialSpec()),
          label = "viewModeToggleVisibility",
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            val label = if (viewMode == FilesViewMode.LIST) "Switch to grid view" else "Switch to list view"
            IconButton(
              onClick = onToggleViewMode,
              modifier = Modifier.size(44.dp),
            ) {
              AnimatedContent(
                targetState = viewMode,
                transitionSpec = {
                  (
                    fadeIn(motion.fastEffectsSpec()) +
                      scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f)
                    ) togetherWith (
                    fadeOut(motion.fastEffectsSpec()) +
                      scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f)
                    )
                },
                label = "viewModeIcon",
              ) { mode ->
                val iconRes = if (mode == FilesViewMode.LIST) {
                  R.drawable.ic_files_grid_view
                } else {
                  R.drawable.ic_files_list_view
                }
                Icon(
                  painter = painterResource(id = iconRes),
                  contentDescription = label,
                  modifier = Modifier.size(22.dp),
                )
              }
            }
            SfmTopBarDefaults.PillDivider()
          }
        }
        SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
      }
    },
  )
}

@Composable
private fun SubfolderTopBar(
  title: String,
  viewMode: FilesViewMode,
  sortOrder: FilesSortOrder,
  onBack: () -> Unit,
  onToggleViewMode: () -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  val motion = MaterialTheme.motionScheme
  SfmTopBar(
    modifier = modifier,
    navigationIcon = {
      SfmTopBarDefaults.BackButton(
        onClick = onBack,
        contentDescription = "Parent folder",
      )
    },
    title = { SfmTopBarDefaults.CompactTitle(title) },
    actions = {
      SfmTopBarDefaults.ActionPill {
        val label = if (viewMode == FilesViewMode.LIST) "Switch to grid view" else "Switch to list view"
        IconButton(
          onClick = onToggleViewMode,
          modifier = Modifier.size(44.dp),
        ) {
          AnimatedContent(
            targetState = viewMode,
            transitionSpec = {
              (
                fadeIn(motion.fastEffectsSpec()) +
                  scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f)
                ) togetherWith (
                fadeOut(motion.fastEffectsSpec()) +
                  scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f)
                )
            },
            label = "subfolderViewModeIcon",
          ) { mode ->
            val iconRes = if (mode == FilesViewMode.LIST) {
              R.drawable.ic_files_grid_view
            } else {
              R.drawable.ic_files_list_view
            }
            Icon(
              painter = painterResource(id = iconRes),
              contentDescription = label,
              modifier = Modifier.size(22.dp),
            )
          }
        }
        SfmTopBarDefaults.PillDivider()
        SortIconButton(
          sortOrder = sortOrder,
          onSortSelect = onSortSelect,
        )
      }
    },
  )
}

@Composable
private fun LensChipRow(
  activeLens: FilesLens,
  onLensSelect: (FilesLens) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val requesters = remember { FilesLens.entries.map { BringIntoViewRequester() } }

  LaunchedEffect(activeLens) {
    requesters[activeLens.ordinal].bringIntoView()
  }

  SfmChipRow(modifier = modifier.fillMaxWidth()) {
    FilesLens.entries.forEach { lens ->
      val selected = lens == activeLens
      SfmFilterChip(
        selected = selected,
        onClick = { onLensSelect(lens) },
        enabled = enabled,
        modifier = Modifier.bringIntoViewRequester(requesters[lens.ordinal]),
      ) {
        SfmFilterChipDefaults.Label(text = lens.label, selected = selected)
      }
    }
  }
}

@Composable
private fun TypesLensSection(
  state: FilesUiState,
  contentPadding: PaddingValues,
  onTypeSelect: (FileTypeCategory?) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onOpenFile: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
  onBadgeClick: (FileEntryItem) -> Unit = {},
  summaryListState: LazyListState = rememberLazyListState(),
  filesListState: LazyListState = rememberLazyListState(),
  filesGridState: LazyGridState = rememberLazyGridState(),
) {
  val motion = MaterialTheme.motionScheme
  AnimatedContent(
    targetState = state.selectedType,
    transitionSpec = {
      val drillingIn = targetState != null && initialState == null
      val goingBack = targetState == null && initialState != null
      when {
        drillingIn -> (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { it / 5 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { -it / 5 }
          )
        goingBack -> (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { -it / 5 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { it / 5 }
          )
        else -> fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
      }
    },
    modifier = modifier,
    label = "typesDrilldown",
  ) { targetType ->
    if (targetType == null) {
      BucketSummaryList(
        title = "File types",
        items = state.typeSummaries,
        labelOf = { it.label },
        iconOf = ::typeBucketIcon,
        bottomContentPadding = contentPadding,
        storageSummary = state.storageSummary,
        onSelect = onTypeSelect,
        listState = summaryListState,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      val drilldownAlpha = rememberLazyAnimatedFloat(
        targetValue = if (state.isSelectionMode) 0.45f else 1f,
        animationSpec = motion.fastEffectsSpec(),
      )
      Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.graphicsLayer { alpha = drilldownAlpha.value }) {
          BucketDrilldownBar(
            backLabel = "All types",
            title = targetType.label,
            onBack = { onTypeSelect(null) },
            enabled = !state.isSelectionMode,
          )
          Spacer(modifier = Modifier.height(8.dp))
        }
        FoldersLensList(
          folders = emptyList(),
          files = state.typeFiles,
          viewMode = state.viewMode,
          sortOrder = state.sortOrder,
          selectedPaths = state.selectedPaths,
          isSelectionMode = state.isSelectionMode,
          nowEpochMillis = state.nowEpochMillis,
          bottomContentPadding = contentPadding,
          onFolderClick = {},
          onFileClick = onFileClick,
          onOpenFile = onOpenFile,
          onItemLongClick = onItemLongClick,
          onMoreClick = onMoreClick,
          onBadgeClick = onBadgeClick,
          onSortSelect = onSortSelect,
          listState = filesListState,
          gridState = filesGridState,
          isLoading = state.isLoadingTypeFiles,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}
