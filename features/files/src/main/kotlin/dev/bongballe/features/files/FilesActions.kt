package dev.bongballe.features.files

import androidx.compose.runtime.Immutable
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.InsightId
import java.io.File

@Immutable
internal data class FilesBrowseActions(
  val onOpenSettings: () -> Unit = {},
  val onLensSelect: (FilesLens) -> Unit = {},
  val onToggleViewMode: () -> Unit = {},
  val onSortSelect: (FilesSortOrder) -> Unit = {},
  val onBreadcrumbClick: (File) -> Unit = {},
  val onNavigateUp: () -> Unit = {},
  val onFolderClick: (FileEntryItem) -> Unit = {},
  val onFileClick: (FileEntryItem) -> Unit = {},
  val onOpenFile: (FileEntryItem) -> Unit = {},
  val onItemLongClick: (FileEntryItem) -> Unit = {},
  val onMoreClick: (FileEntryItem) -> Unit = {},
  val onBadgeClick: (FileEntryItem) -> Unit = {},
  val onTypeSelect: (FileTypeCategory?) -> Unit = {},
  val onReviewReclaimable: (String?) -> Unit = {},
)

@Immutable
internal data class FilesSelectionActions(
  val onClearSelection: () -> Unit = {},
  val onToggleSelectAll: () -> Unit = {},
  val onBatchShare: () -> Unit = {},
  val onBatchMove: () -> Unit = {},
  val onBatchCopy: () -> Unit = {},
  val onBatchTrash: () -> Unit = {},
)

@Immutable
internal data class FilesDossierActions(
  val onDossierClick: (DossierCardUiModel) -> Unit = {},
  val onDossierBack: () -> Unit = {},
  val onDossierTogglePin: () -> Unit = {},
  val onDossierRenameClick: () -> Unit = {},
  val onDossierDeleteClick: () -> Unit = {},
  val onDossierFilterSelect: (DossierFilter) -> Unit = {},
  val onDossierAddToCalendar: (DossierDeadlineUi) -> Unit = {},
  val onAskAboutDossier: () -> Unit = {},
  val onAddToExistingDossier: (String, FileEntryItem) -> Unit = { _, _ -> },
  val onCreateDossierWithItem: (String, FileEntryItem) -> Unit = { _, _ -> },
  val onAddToDossierDismiss: () -> Unit = {},
  val onRenameDossierConfirm: (String, String) -> Unit = { _, _ -> },
  val onRenameDossierDismiss: () -> Unit = {},
  val onOpenMergeDossiers: (String?) -> Unit = {},
  val onMergeDossierToggle: (String) -> Unit = {},
  val onMergeDossiersNameChange: (String) -> Unit = {},
  val onMergeDossiersConfirm: () -> Unit = {},
  val onMergeDossiersDismiss: () -> Unit = {},
  val onDeleteDossierConfirm: (String) -> Unit = {},
  val onDeleteDossierDismiss: () -> Unit = {},
)

@Immutable
internal data class FilesTrashActions(
  val onEmptyTrashRequest: () -> Unit = {},
  val onRestoreTrash: (TrashedEntryItem) -> Unit = {},
  val onEmptyTrashConfirm: () -> Unit = {},
  val onEmptyTrashDismiss: () -> Unit = {},
)

@Immutable
internal data class FilesSheetActions(
  val onDismissActionSheet: () -> Unit = {},
  val onSheetShareClean: (FileEntryItem) -> Unit = {},
  val onSheetShare: (FileEntryItem) -> Unit = {},
  val onSheetRename: (FileEntryItem) -> Unit = {},
  val onSheetMove: (FileEntryItem) -> Unit = {},
  val onSheetCopy: (FileEntryItem) -> Unit = {},
  val onSheetAddToDossier: (FileEntryItem) -> Unit = {},
  val onSheetRemoveFromDossier: (FileEntryItem) -> Unit = {},
  val onSheetDetails: (FileEntryItem) -> Unit = {},
  val onSheetTrash: (FileEntryItem) -> Unit = {},
  val onSheetInsightClick: (FileEntryItem) -> Unit = {},
  val onRenameConfirm: (FileEntryItem, String) -> Unit = { _, _ -> },
  val onRenameDismiss: () -> Unit = {},
  val onDetailsDismiss: () -> Unit = {},
  val onPickerNavigateUp: () -> Unit = {},
  val onPickerOpenFolder: (File) -> Unit = {},
  val onPickerConfirm: () -> Unit = {},
  val onPickerDismiss: () -> Unit = {},
  val onDismissInsightSheet: () -> Unit = {},
  val onInsightOpenDocument: (DocumentId) -> Unit = {},
  val onInsightAddToCalendar: (ActiveFileInsightSheet.Deadline) -> Unit = {},
  val onInsightIgnore: (InsightId, FileBadgeKind) -> Unit = { _, _ -> },
  val onInsightToggleDuplicateMember: (DocumentId) -> Unit = {},
  val onInsightTrashDuplicateSelection: () -> Unit = {},
  val onDismissImageViewer: () -> Unit = {},
  val onOpenExternalImage: (File) -> Unit = {},
)

@Immutable
internal data class FilesActions(
  val browse: FilesBrowseActions = FilesBrowseActions(),
  val selection: FilesSelectionActions = FilesSelectionActions(),
  val dossier: FilesDossierActions = FilesDossierActions(),
  val trash: FilesTrashActions = FilesTrashActions(),
  val sheets: FilesSheetActions = FilesSheetActions(),
)
