package dev.bongballe.features.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.model.DocumentId
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File

@Composable
fun FilesScreen(
  contentPadding: PaddingValues,
  onOpenSettings: () -> Unit,
  onShareClean: (DocumentId) -> Unit,
  modifier: Modifier = Modifier,
  reselectTick: Int = 0,
  viewModel: FilesViewModel = metroViewModel(),
) {
  val context = LocalContext.current
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  var lastReselectTick by remember { mutableIntStateOf(reselectTick) }

  LaunchedEffect(reselectTick) {
    if (reselectTick != lastReselectTick) {
      lastReselectTick = reselectTick
      viewModel.navigateToStorageRoot()
    }
  }

  LaunchedEffect(uiState.snackbarEvent) {
    val event = uiState.snackbarEvent ?: return@LaunchedEffect
    when (event) {
      is FilesSnackbarEvent.Message -> {
        snackbarHostState.showSnackbar(message = event.text, duration = SnackbarDuration.Short)
      }
      is FilesSnackbarEvent.UndoTrash -> {
        val result = snackbarHostState.showSnackbar(
          message = "Moved ${event.displayName} to Trash",
          actionLabel = "Undo",
          duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) {
          viewModel.undoTrash(event.documentId, event.displayName)
        }
      }
    }
    viewModel.consumeSnackbar(event.id)
  }

  BackHandler(enabled = uiState.canHandleBack) {
    viewModel.navigateUp()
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
    onFolderClick = { folder -> viewModel.navigateToDirectory(folder.file) },
    onFileClick = { file ->
      if (!openFileNatively(context, file.file)) {
        viewModel.showMessage("No app installed to open ${file.name}")
      }
    },
    onMoreClick = viewModel::openActionSheet,
    onSourceSelect = viewModel::selectSource,
    onTypeSelect = viewModel::selectType,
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
    onSheetAddToDossier = {
      viewModel.dismissActionSheet()
      viewModel.showMessage("Dossiers arrive in the next update")
    },
    onSheetDetails = viewModel::openDetailsDialog,
    onSheetTrash = viewModel::trashFile,
    onRenameConfirm = viewModel::confirmRename,
    onRenameDismiss = viewModel::dismissRenameDialog,
    onDetailsDismiss = viewModel::dismissDetailsDialog,
    onPickerNavigateUp = viewModel::navigateFolderPickerUp,
    onPickerOpenFolder = viewModel::navigateFolderPicker,
    onPickerConfirm = viewModel::confirmFolderPicker,
    onPickerDismiss = viewModel::dismissFolderPicker,
    onEmptyTrashConfirm = viewModel::confirmEmptyTrash,
    onEmptyTrashDismiss = viewModel::dismissEmptyTrash,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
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
  onMoreClick: (FileEntryItem) -> Unit,
  onSourceSelect: (SourceBucket?) -> Unit,
  onTypeSelect: (TypeBucket?) -> Unit,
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
  onSheetDetails: (FileEntryItem) -> Unit,
  onSheetTrash: (FileEntryItem) -> Unit,
  onRenameConfirm: (FileEntryItem, String) -> Unit,
  onRenameDismiss: () -> Unit,
  onDetailsDismiss: () -> Unit,
  onPickerNavigateUp: () -> Unit,
  onPickerOpenFolder: (File) -> Unit,
  onPickerConfirm: () -> Unit,
  onPickerDismiss: () -> Unit,
  onEmptyTrashConfirm: () -> Unit,
  onEmptyTrashDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme

  Box(modifier = modifier.fillMaxSize()) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(top = contentPadding.calculateTopPadding()),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      FilesHeaderRow(
        viewMode = state.viewMode,
        showViewToggle = state.supportsViewToggle,
        onToggleViewMode = onToggleViewMode,
        onOpenSettings = onOpenSettings,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
      )

      LensChipRow(
        activeLens = state.activeLens,
        onLensSelect = onLensSelect,
      )

      when (state.activeLens) {
        FilesLens.FOLDERS -> {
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
            nowEpochMillis = state.nowEpochMillis,
            bottomContentPadding = contentPadding,
            onFolderClick = onFolderClick,
            onFileClick = onFileClick,
            onMoreClick = onMoreClick,
            onSortSelect = onSortSelect,
            modifier = Modifier.weight(1f),
          )
        }
        FilesLens.DOSSIERS -> {
          Box(
            modifier = Modifier
              .weight(1f)
              .padding(horizontal = 16.dp),
          ) {
            EmptyStateCard(
              iconRes = R.drawable.ic_files_dossier,
              title = "Living Dossiers",
              subtitle = "Automatic virtual groups across folders arrive in the next update.",
            )
          }
        }
        FilesLens.SOURCES -> {
          SourcesLensSection(
            state = state,
            contentPadding = contentPadding,
            onSourceSelect = onSourceSelect,
            onFileClick = onFileClick,
            onMoreClick = onMoreClick,
            onSortSelect = onSortSelect,
            modifier = Modifier.weight(1f),
          )
        }
        FilesLens.TYPES -> {
          TypesLensSection(
            state = state,
            contentPadding = contentPadding,
            onTypeSelect = onTypeSelect,
            onFileClick = onFileClick,
            onMoreClick = onMoreClick,
            onSortSelect = onSortSelect,
            modifier = Modifier.weight(1f),
          )
        }
        FilesLens.TRASH -> {
          TrashLensList(
            trashedItems = state.trashedItems,
            nowEpochMillis = state.nowEpochMillis,
            bottomContentPadding = contentPadding,
            onEmptyTrashClick = onEmptyTrashRequest,
            onRestoreClick = onRestoreTrash,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }

    SnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = contentPadding.calculateBottomPadding() + 8.dp, start = 16.dp, end = 16.dp),
    )
  }

  state.actionSheetItem?.let { item ->
    ModalBottomSheet(
      onDismissRequest = onDismissActionSheet,
      containerColor = colors.surfaceContainerLow,
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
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
      )
    }
  }

  state.folderPicker?.let { picker ->
    ModalBottomSheet(
      onDismissRequest = onPickerDismiss,
      containerColor = colors.surfaceContainerLow,
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
      FolderPickerSheetContent(
        picker = picker,
        onNavigateUp = onPickerNavigateUp,
        onOpenFolder = onPickerOpenFolder,
        onConfirm = onPickerConfirm,
        onDismiss = onPickerDismiss,
      )
    }
  }

  state.renameTarget?.let { target ->
    RenameFileDialog(
      target = target,
      onConfirm = { newName -> onRenameConfirm(target, newName) },
      onDismiss = onRenameDismiss,
    )
  }

  state.detailsTarget?.let { target ->
    FileDetailsDialog(
      target = target,
      nowEpochMillis = state.nowEpochMillis,
      onDismiss = onDetailsDismiss,
    )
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
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = "Files",
      style = typography.headlineLargeEmphasized,
      modifier = Modifier.weight(1f),
    )
    Surface(
      shape = CircleShape,
      color = colors.surfaceContainerLow,
      contentColor = colors.onSurface,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (showViewToggle) {
          val iconRes = if (viewMode == FilesViewMode.LIST) {
            R.drawable.ic_files_grid_view
          } else {
            R.drawable.ic_files_list_view
          }
          val label = if (viewMode == FilesViewMode.LIST) "Switch to grid view" else "Switch to list view"
          IconButton(onClick = onToggleViewMode, modifier = Modifier.size(44.dp)) {
            Icon(
              painter = painterResource(id = iconRes),
              contentDescription = label,
              modifier = Modifier.size(21.dp),
            )
          }
          Box(
            modifier = Modifier
              .size(width = 1.dp, height = 20.dp)
              .background(colors.outlineVariant),
          )
        }
        IconButton(onClick = onOpenSettings, modifier = Modifier.size(44.dp)) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_settings),
            contentDescription = "Settings",
            modifier = Modifier.size(22.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun LensChipRow(
  activeLens: FilesLens,
  onLensSelect: (FilesLens) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val listState = androidx.compose.foundation.lazy.rememberLazyListState()
  val isPreview = androidx.compose.ui.platform.LocalInspectionMode.current

  LaunchedEffect(activeLens) {
    if (isPreview) {
      listState.scrollToItem(activeLens.ordinal)
    } else {
      listState.animateScrollToItem(activeLens.ordinal)
    }
  }

  LazyRow(
    state = listState,
    contentPadding = PaddingValues(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    items(FilesLens.entries, key = { it.name }) { lens ->
      val selected = lens == activeLens
      Surface(
        onClick = { onLensSelect(lens) },
        shape = CircleShape,
        color = if (selected) colors.onSurface else colors.surfaceContainerHigh,
        contentColor = if (selected) colors.surface else colors.onSurface,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          if (selected) {
            Icon(
              painter = painterResource(id = R.drawable.ic_files_check),
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
          }
          Text(
            text = lens.label,
            style = if (selected) typography.labelLargeEmphasized else typography.labelLarge,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun SourcesLensSection(
  state: FilesUiState,
  contentPadding: PaddingValues,
  onSourceSelect: (SourceBucket?) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  val selected = state.selectedSource
  if (selected == null) {
    BucketSummaryList(
      title = "Sources",
      items = state.sourceSummaries,
      labelOf = { it.label },
      iconOf = ::sourceBucketIcon,
      bottomContentPadding = contentPadding,
      onSelect = onSourceSelect,
      modifier = modifier,
    )
  } else {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      BucketDrilldownBar(
        backLabel = "All sources",
        title = selected.label,
        onBack = { onSourceSelect(null) },
      )
      FoldersLensList(
        folders = emptyList(),
        files = state.sourceFiles,
        viewMode = state.viewMode,
        sortOrder = state.sortOrder,
        nowEpochMillis = state.nowEpochMillis,
        bottomContentPadding = contentPadding,
        onFolderClick = {},
        onFileClick = onFileClick,
        onMoreClick = onMoreClick,
        onSortSelect = onSortSelect,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun TypesLensSection(
  state: FilesUiState,
  contentPadding: PaddingValues,
  onTypeSelect: (TypeBucket?) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  val selected = state.selectedType
  if (selected == null) {
    BucketSummaryList(
      title = "File types",
      items = state.typeSummaries,
      labelOf = { it.label },
      iconOf = ::typeBucketIcon,
      bottomContentPadding = contentPadding,
      onSelect = onTypeSelect,
      modifier = modifier,
    )
  } else {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      BucketDrilldownBar(
        backLabel = "All types",
        title = selected.label,
        onBack = { onTypeSelect(null) },
      )
      FoldersLensList(
        folders = emptyList(),
        files = state.typeFiles,
        viewMode = state.viewMode,
        sortOrder = state.sortOrder,
        nowEpochMillis = state.nowEpochMillis,
        bottomContentPadding = contentPadding,
        onFolderClick = {},
        onFileClick = onFileClick,
        onMoreClick = onMoreClick,
        onSortSelect = onSortSelect,
        modifier = Modifier.weight(1f),
      )
    }
  }
}
