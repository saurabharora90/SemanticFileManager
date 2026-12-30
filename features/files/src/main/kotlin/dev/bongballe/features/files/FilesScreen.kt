package dev.bongballe.features.files

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.design.SfmChipRow
import dev.bongballe.libs.design.SfmFilterChip
import dev.bongballe.libs.design.SfmFilterChipDefaults
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.model.DocumentId
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File

@Composable
fun FilesScreen(
  contentPadding: PaddingValues,
  onOpenSettings: () -> Unit,
  onShareClean: (DocumentId) -> Unit,
  onSuppressBottomChromeChange: (Boolean) -> Unit,
  onAskAboutDossier: (String) -> Unit,
  onReviewReclaimable: () -> Unit,
  modifier: Modifier = Modifier,
  reselectTick: Int = 0,
  viewModel: FilesViewModel = metroViewModel(),
) {
  val context = LocalContext.current
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val latestOnSuppressBottomChromeChange by rememberUpdatedState(onSuppressBottomChromeChange)
  var lastReselectTick by remember { mutableIntStateOf(reselectTick) }

  LaunchedEffect(reselectTick) {
    if (reselectTick != lastReselectTick) {
      lastReselectTick = reselectTick
      viewModel.navigateToStorageRoot()
    }
  }

  LaunchedEffect(uiState.shouldSuppressBottomChrome) {
    latestOnSuppressBottomChromeChange(uiState.shouldSuppressBottomChrome)
  }

  DisposableEffect(Unit) {
    onDispose { latestOnSuppressBottomChromeChange(false) }
  }

  LaunchedEffect(uiState.snackbarEvent) {
    val event = uiState.snackbarEvent ?: return@LaunchedEffect
    when (event) {
      is FilesSnackbarEvent.Message -> {
        snackbarHostState.showSnackbar(message = event.text, duration = SnackbarDuration.Short)
      }
      is FilesSnackbarEvent.UndoTrash -> {
        val label = if (event.trashedItems.size == 1) {
          "Moved ${event.trashedItems.first().second} to Trash"
        } else {
          "Moved ${event.trashedItems.size} files to Trash"
        }
        val result = snackbarHostState.showSnackbar(
          message = label,
          actionLabel = "Undo",
          duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) {
          viewModel.undoTrash(event.trashedItems)
        }
      }
    }
    viewModel.consumeSnackbar(event.id)
  }

  BackHandler(enabled = uiState.canHandleBack) { viewModel.navigateUp() }

  FilesContent(
    state = uiState,
    contentPadding = contentPadding,
    snackbarHostState = snackbarHostState,
    onOpenSettings = onOpenSettings,
    onLensSelect = viewModel::selectLens,
    onToggleViewMode = viewModel::toggleViewMode,
    onSortSelect = viewModel::setSortOrder,
    onBreadcrumbClick = viewModel::navigateToDirectory,
    onFolderClick = { folder ->
      if (uiState.isSelectionMode) viewModel.toggleSelection(folder) else viewModel.navigateToDirectory(folder.file)
    },
    onFileClick = { file ->
      if (uiState.isSelectionMode) {
        viewModel.toggleSelection(file)
      } else if (!openFileNatively(context, file.file)) {
        viewModel.showMessage("No app installed to open ${file.name}")
      }
    },
    onItemLongClick = { item ->
      if (uiState.isSelectionMode) viewModel.toggleSelection(item) else viewModel.startSelection(item)
    },
    onMoreClick = viewModel::openActionSheet,
    onClearSelection = viewModel::clearSelection,
    onToggleSelectAll = viewModel::selectAllVisible,
    onBatchShare = {
      val files = uiState.selectedItems.filter { !it.isDirectory }.map { it.file }
      if (!shareFilesNatively(context, files)) {
        viewModel.showMessage("Could not share selected files")
      } else {
        viewModel.clearSelection()
      }
    },
    onBatchMove = { viewModel.openBatchFolderPicker(FolderPickerMode.MOVE) },
    onBatchCopy = { viewModel.openBatchFolderPicker(FolderPickerMode.COPY) },
    onBatchTrash = viewModel::trashSelectedFiles,
    onTypeSelect = viewModel::selectType,
    onReviewReclaimable = onReviewReclaimable,
    onDossierClick = { dossier -> viewModel.openDossier(dossier.id) },
    onDossierBack = viewModel::closeDossier,
    onDossierTogglePin = { uiState.activeDossier?.let { viewModel.togglePinDossier(it.id) } },
    onDossierRenameClick = { uiState.activeDossier?.let(viewModel::openRenameDossierDialog) },
    onDossierFilterSelect = viewModel::selectDossierFilter,
    onDossierAddToCalendar = { deadline ->
      if (!openAddToCalendar(context, deadline.title, deadline.dueDateIso)) {
        viewModel.showMessage("No calendar app available")
      }
    },
    onAskAboutDossier = { uiState.activeDossier?.let { onAskAboutDossier(it.name) } },
    onEmptyTrashRequest = viewModel::requestEmptyTrash,
    onRestoreTrash = viewModel::restoreTrashedDocument,
    onDismissActionSheet = viewModel::dismissActionSheet,
    onSheetOpen = { item ->
      viewModel.dismissActionSheet()
      if (item.isDirectory) {
        viewModel.navigateToDirectory(item.file)
      } else if (!openFileNatively(context, item.file)) {
        viewModel.showMessage("No app installed to open ${item.name}")
      }
    },
    onSheetShareClean = { item ->
      viewModel.dismissActionSheet()
      item.documentId?.let(onShareClean)
        ?: viewModel.showMessage("Share Clean supports files inside storage")
    },
    onSheetShare = { item ->
      viewModel.dismissActionSheet()
      if (!shareFileNatively(context, item.file)) {
        viewModel.showMessage("Could not share ${item.name}")
      }
    },
    onSheetRename = viewModel::openRenameDialog,
    onSheetMove = { item -> viewModel.openFolderPicker(item, FolderPickerMode.MOVE) },
    onSheetCopy = { item -> viewModel.openFolderPicker(item, FolderPickerMode.COPY) },
    onSheetAddToDossier = viewModel::openAddToDossierSheet,
    onSheetRemoveFromDossier = viewModel::removeDocumentFromActiveDossier,
    onSheetDetails = viewModel::openDetailsDialog,
    onSheetTrash = viewModel::trashFile,
    onRenameConfirm = viewModel::confirmRename,
    onRenameDismiss = viewModel::dismissRenameDialog,
    onDetailsDismiss = viewModel::dismissDetailsDialog,
    onAddToExistingDossier = { dossierId, item -> viewModel.addDocumentToExistingDossier(dossierId, item) },
    onCreateDossierWithItem = { name, item -> viewModel.createDossierWithDocument(name, item) },
    onAddToDossierDismiss = viewModel::dismissAddToDossierSheet,
    onRenameDossierConfirm = viewModel::confirmRenameDossier,
    onRenameDossierDismiss = viewModel::dismissRenameDossierDialog,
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
  onTypeSelect: (TypeBucket?) -> Unit,
  onReviewReclaimable: () -> Unit,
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
  onSheetOpen: (FileEntryItem) -> Unit,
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
) {
  val visible = state.visibleSelectableItems
  val allVisibleSelected = visible.isNotEmpty() && visible.all { it.relativePath in state.selectedPaths }
  val activeDossier = state.activeDossier
  val motion = MaterialTheme.motionScheme
  val dossiersListState = rememberLazyListState()
  val typesSummaryListState = rememberLazyListState()
  val trashListState = rememberLazyListState()

  Box(modifier = modifier.fillMaxSize()) {
    AnimatedContent(
      targetState = activeDossier,
      contentKey = { it?.id },
      transitionSpec = {
        val enteringDetail = targetState != null && initialState == null
        val exitingDetail = targetState == null && initialState != null
        when {
          enteringDetail -> (
            fadeIn(motion.defaultEffectsSpec()) +
              slideInHorizontally(motion.defaultSpatialSpec()) { it / 5 } +
              scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)
            ) togetherWith (
            fadeOut(motion.fastEffectsSpec()) +
              slideOutHorizontally(motion.defaultSpatialSpec()) { -it / 10 }
            )
          exitingDetail -> (
            fadeIn(motion.defaultEffectsSpec()) +
              slideInHorizontally(motion.defaultSpatialSpec()) { -it / 10 }
            ) togetherWith (
            fadeOut(motion.fastEffectsSpec()) +
              slideOutHorizontally(motion.defaultSpatialSpec()) { it / 5 } +
              scaleOut(motion.defaultSpatialSpec(), targetScale = 0.96f)
            )
          else -> fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
        }
      },
      label = "dossierDetailTransition",
    ) { targetDossier ->
      if (targetDossier != null) {
        DossierDetailContent(
          dossier = targetDossier,
          activeFilter = state.activeDossierFilter,
          selectedPaths = state.selectedPaths,
          isSelectionMode = state.isSelectionMode,
          allVisibleSelected = allVisibleSelected,
          nowEpochMillis = state.nowEpochMillis,
          contentPadding = contentPadding,
          onBack = onDossierBack,
          onTogglePin = onDossierTogglePin,
          onRenameClick = onDossierRenameClick,
          onFilterSelect = onDossierFilterSelect,
          onAddToCalendar = onDossierAddToCalendar,
          onFileClick = onFileClick,
          onFileLongClick = onItemLongClick,
          onMoreClick = onMoreClick,
          onClearSelection = onClearSelection,
          onToggleSelectAll = onToggleSelectAll,
          onAskAboutDossier = onAskAboutDossier,
        )
      } else {
        FilesMainColumn(
          state = state,
          allVisibleSelected = allVisibleSelected,
          contentPadding = contentPadding,
          dossiersListState = dossiersListState,
          typesSummaryListState = typesSummaryListState,
          trashListState = trashListState,
          onOpenSettings = onOpenSettings,
          onLensSelect = onLensSelect,
          onToggleViewMode = onToggleViewMode,
          onSortSelect = onSortSelect,
          onBreadcrumbClick = onBreadcrumbClick,
          onFolderClick = onFolderClick,
          onFileClick = onFileClick,
          onItemLongClick = onItemLongClick,
          onMoreClick = onMoreClick,
          onClearSelection = onClearSelection,
          onToggleSelectAll = onToggleSelectAll,
          onTypeSelect = onTypeSelect,
          onReviewReclaimable = onReviewReclaimable,
          onDossierClick = onDossierClick,
          onEmptyTrashRequest = onEmptyTrashRequest,
          onRestoreTrash = onRestoreTrash,
        )
      }
    }

    AnimatedVisibility(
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
        onShareClick = onBatchShare,
        onMoveClick = onBatchMove,
        onCopyClick = onBatchCopy,
        onTrashClick = onBatchTrash,
      )
    }

    val snackbarBottomPadding by animateDpAsState(
      targetValue = if (state.isSelectionMode) {
        contentPadding.calculateBottomPadding() + 88.dp
      } else {
        contentPadding.calculateBottomPadding() + 8.dp
      },
      animationSpec = motion.defaultSpatialSpec(),
      label = "snackbarBottomPadding",
    )
    SnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = snackbarBottomPadding, start = 16.dp, end = 16.dp),
    )
  }

  FilesModalHosts(
    state = state,
    onDismissActionSheet = onDismissActionSheet,
    onSheetOpen = onSheetOpen,
    onSheetShareClean = onSheetShareClean,
    onSheetShare = onSheetShare,
    onSheetRename = onSheetRename,
    onSheetMove = onSheetMove,
    onSheetCopy = onSheetCopy,
    onSheetAddToDossier = onSheetAddToDossier,
    onSheetRemoveFromDossier = onSheetRemoveFromDossier,
    onSheetDetails = onSheetDetails,
    onSheetTrash = onSheetTrash,
    onRenameConfirm = onRenameConfirm,
    onRenameDismiss = onRenameDismiss,
    onDetailsDismiss = onDetailsDismiss,
    onAddToExistingDossier = onAddToExistingDossier,
    onCreateDossierWithItem = onCreateDossierWithItem,
    onAddToDossierDismiss = onAddToDossierDismiss,
    onRenameDossierConfirm = onRenameDossierConfirm,
    onRenameDossierDismiss = onRenameDossierDismiss,
    onPickerNavigateUp = onPickerNavigateUp,
    onPickerOpenFolder = onPickerOpenFolder,
    onPickerConfirm = onPickerConfirm,
    onPickerDismiss = onPickerDismiss,
    onEmptyTrashConfirm = onEmptyTrashConfirm,
    onEmptyTrashDismiss = onEmptyTrashDismiss,
  )
}

@Composable
private fun FilesMainColumn(
  state: FilesUiState,
  allVisibleSelected: Boolean,
  contentPadding: PaddingValues,
  dossiersListState: LazyListState,
  typesSummaryListState: LazyListState,
  trashListState: LazyListState,
  onOpenSettings: () -> Unit,
  onLensSelect: (FilesLens) -> Unit,
  onToggleViewMode: () -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  onBreadcrumbClick: (File) -> Unit,
  onFolderClick: (FileEntryItem) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  onTypeSelect: (TypeBucket?) -> Unit,
  onReviewReclaimable: () -> Unit,
  onDossierClick: (DossierCardUiModel) -> Unit,
  onEmptyTrashRequest: () -> Unit,
  onRestoreTrash: (TrashedEntryItem) -> Unit,
) {
  val motion = MaterialTheme.motionScheme
  val listBottomPadding = if (state.isSelectionMode) {
    PaddingValues(bottom = contentPadding.calculateBottomPadding() + 88.dp)
  } else {
    contentPadding
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(top = contentPadding.calculateTopPadding()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column {
      AnimatedContent(
        targetState = state.isSelectionMode,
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
      ) { selecting ->
        if (selecting) {
          SelectionTopBar(
            selectedCount = state.selectedPaths.size,
            allVisibleSelected = allVisibleSelected,
            onClearSelection = onClearSelection,
            onToggleSelectAll = onToggleSelectAll,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
          )
        } else {
          FilesHeaderRow(
            viewMode = state.viewMode,
            showViewToggle = state.supportsViewToggle,
            onToggleViewMode = onToggleViewMode,
            onOpenSettings = onOpenSettings,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
          )
        }
      }
      AnimatedVisibility(
        visible = !state.isSelectionMode,
        enter = fadeIn(motion.fastEffectsSpec()) + expandVertically(motion.defaultSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec()),
        label = "lensChipRowVisibility",
      ) {
        Column {
          Spacer(modifier = Modifier.height(10.dp))
          LensChipRow(activeLens = state.activeLens, onLensSelect = onLensSelect)
        }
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
          Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            BreadcrumbStorageBar(
              breadcrumbs = state.breadcrumbs,
              freeSpaceLabel = state.freeSpaceLabel,
              onBreadcrumbClick = onBreadcrumbClick,
            )
            FoldersLensList(
              folders = state.folders,
              files = state.files,
              viewMode = state.viewMode,
              sortOrder = state.sortOrder,
              selectedPaths = state.selectedPaths,
              isSelectionMode = state.isSelectionMode,
              nowEpochMillis = state.nowEpochMillis,
              bottomContentPadding = listBottomPadding,
              onFolderClick = onFolderClick,
              onFileClick = onFileClick,
              onItemLongClick = onItemLongClick,
              onMoreClick = onMoreClick,
              onSortSelect = onSortSelect,
              modifier = Modifier.weight(1f),
            )
          }
        }
        FilesLens.DOSSIERS -> {
          DossiersLensContent(
            dossiers = state.dossiers,
            reclaimableBytes = state.reclaimableBytes,
            bottomContentPadding = listBottomPadding,
            onReviewReclaimable = onReviewReclaimable,
            onDossierClick = onDossierClick,
            listState = dossiersListState,
            modifier = Modifier.fillMaxSize(),
          )
        }
        FilesLens.TYPES -> {
          TypesLensSection(
            state = state,
            contentPadding = listBottomPadding,
            summaryListState = typesSummaryListState,
            onTypeSelect = onTypeSelect,
            onFileClick = onFileClick,
            onItemLongClick = onItemLongClick,
            onMoreClick = onMoreClick,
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
private fun FilesModalHosts(
  state: FilesUiState,
  onDismissActionSheet: () -> Unit,
  onSheetOpen: (FileEntryItem) -> Unit,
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
) {
  state.actionSheetItem?.let { item ->
    SfmModalBottomSheet(onDismissRequest = onDismissActionSheet) {
      FileActionSheetContent(
        item = item,
        nowEpochMillis = state.nowEpochMillis,
        onOpenClick = { onSheetOpen(item) },
        onShareCleanClick = { onSheetShareClean(item) },
        onShareClick = { onSheetShare(item) },
        onRenameClick = { onSheetRename(item) },
        onMoveClick = { onSheetMove(item) },
        onCopyClick = { onSheetCopy(item) },
        onAddToDossierClick = { onSheetAddToDossier(item) },
        onDetailsClick = { onSheetDetails(item) },
        onTrashClick = { onSheetTrash(item) },
        onRemoveFromDossierClick = if (state.activeDossier != null) {
          { onSheetRemoveFromDossier(item) }
        } else {
          null
        },
      )
    }
  }

  state.folderPicker?.let { picker ->
    SfmModalBottomSheet(onDismissRequest = onPickerDismiss) {
      FolderPickerSheetContent(
        picker = picker,
        onNavigateUp = onPickerNavigateUp,
        onOpenFolder = onPickerOpenFolder,
        onConfirm = onPickerConfirm,
        onDismiss = onPickerDismiss,
      )
    }
  }

  state.addToDossierTarget?.let { target ->
    SfmModalBottomSheet(onDismissRequest = onAddToDossierDismiss) {
      AddToDossierSheetContent(
        item = target,
        dossiers = state.dossiers,
        onAddToExisting = { dossierId -> onAddToExistingDossier(dossierId, target) },
        onCreateNew = { name -> onCreateDossierWithItem(name, target) },
        onDismiss = onAddToDossierDismiss,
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
        AnimatedVisibility(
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
private fun LensChipRow(
  activeLens: FilesLens,
  onLensSelect: (FilesLens) -> Unit,
) {
  val listState = rememberLazyListState()
  val isPreview = LocalInspectionMode.current

  LaunchedEffect(activeLens) {
    if (isPreview) listState.scrollToItem(activeLens.ordinal) else listState.animateScrollToItem(activeLens.ordinal)
  }

  SfmChipRow(listState = listState) {
    items(FilesLens.entries, key = { it.name }) { lens ->
      val selected = lens == activeLens
      SfmFilterChip(selected = selected, onClick = { onLensSelect(lens) }) {
        SfmFilterChipDefaults.Label(text = lens.label, selected = selected)
      }
    }
  }
}

@Composable
private fun TypesLensSection(
  state: FilesUiState,
  contentPadding: PaddingValues,
  onTypeSelect: (TypeBucket?) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
  summaryListState: LazyListState = rememberLazyListState(),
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
        onSelect = onTypeSelect,
        listState = summaryListState,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Column(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
          visible = !state.isSelectionMode,
          enter = fadeIn(motion.fastEffectsSpec()) + expandVertically(motion.defaultSpatialSpec()),
          exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec()),
          label = "bucketDrilldownBar",
        ) {
          Column {
            BucketDrilldownBar(backLabel = "All types", title = targetType.label, onBack = { onTypeSelect(null) })
            Spacer(modifier = Modifier.height(8.dp))
          }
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
          onItemLongClick = onItemLongClick,
          onMoreClick = onMoreClick,
          onSortSelect = onSortSelect,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}
