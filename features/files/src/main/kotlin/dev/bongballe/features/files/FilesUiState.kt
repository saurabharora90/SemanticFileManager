package dev.bongballe.features.files

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.TrashedDocument
import java.io.File

enum class FilesLens(val label: String) {
  FOLDERS("Folders"),
  DOSSIERS("Dossiers"),
  TYPES("Types"),
  TRASH("Trash"),
}

enum class FilesViewMode {
  LIST,
  GRID,
}

enum class FilesSortOrder(val label: String) {
  NAME("Name"),
  NEWEST("Newest"),
  LARGEST("Largest"),
}

enum class TypeBucket(val label: String, val documentTypes: Set<DocumentType>) {
  PDFS("PDFs", setOf(DocumentType.PDF)),
  IMAGES("Images", setOf(DocumentType.IMAGE)),
  WORD_DOCS("Word Docs", setOf(DocumentType.DOCX)),
  TEXT_NOTES("Text & Notes", setOf(DocumentType.TEXT, DocumentType.MARKDOWN)),
}

enum class DossierFilter(val label: String) {
  ALL("All"),
  PDFS("PDFs"),
  IMAGES("Images"),
  DOWNLOADS("Downloads"),
  DOCUMENTS("Documents"),
  WHATSAPP("WhatsApp"),
  SCREENSHOTS("Screenshots"),
}

data class BreadcrumbSegment(val label: String, val directory: File)

enum class FileBadgeKind {
  DEADLINE,
  DUPLICATE,
}

data class FileBadge(val label: String, val kind: FileBadgeKind)

data class FileEntryItem(
  val file: File,
  val documentId: DocumentId?,
  val name: String,
  val isDirectory: Boolean,
  val documentType: DocumentType,
  val sizeBytes: Long,
  val childCount: Int?,
  val lastModifiedEpochMillis: Long,
  val parentLabel: String,
  val relativePath: String,
  val badge: FileBadge? = null,
  val dossierName: String? = null,
)

data class DossierDeadlineUi(val title: String, val dueDateIso: String, val badgeLabel: String)

data class DossierCardUiModel(
  val id: String,
  val name: String,
  val isPinned: Boolean,
  val fileCount: Int,
  val folderCount: Int,
  val sourceLabels: List<String>,
  val deadline: DossierDeadlineUi?,
  val files: List<FileEntryItem>,
)

data class BucketSummary<T>(val bucket: T, val fileCount: Int, val totalBytes: Long)

data class TrashedEntryItem(val document: TrashedDocument, val documentType: DocumentType, val daysRemaining: Int)

enum class FolderPickerMode {
  MOVE,
  COPY,
}

data class FolderPickerState(
  val mode: FolderPickerMode,
  val sources: List<FileEntryItem>,
  val currentDirectory: File,
  val breadcrumbs: List<BreadcrumbSegment>,
  val subdirectories: List<File>,
  val canConfirmHere: Boolean,
)

sealed interface FilesSnackbarEvent {
  val id: Long

  data class Message(override val id: Long, val text: String) : FilesSnackbarEvent

  data class UndoTrash(override val id: Long, val trashedItems: List<Pair<DocumentId, String>>) : FilesSnackbarEvent
}

data class FilesUiState(
  val activeLens: FilesLens = FilesLens.FOLDERS,
  val viewMode: FilesViewMode = FilesViewMode.LIST,
  val sortOrder: FilesSortOrder = FilesSortOrder.NAME,
  val currentDirectory: File? = null,
  val isAtStorageRoot: Boolean = true,
  val breadcrumbs: List<BreadcrumbSegment> = emptyList(),
  val freeSpaceLabel: String = "",
  val folders: List<FileEntryItem> = emptyList(),
  val files: List<FileEntryItem> = emptyList(),
  val typeSummaries: List<BucketSummary<TypeBucket>> = emptyList(),
  val selectedType: TypeBucket? = null,
  val typeFiles: List<FileEntryItem> = emptyList(),
  val trashedItems: List<TrashedEntryItem> = emptyList(),
  val totalTrashBytes: Long = 0L,
  val dossiers: List<DossierCardUiModel> = emptyList(),
  val reclaimableBytes: Long = 0L,
  val activeDossierId: String? = null,
  val activeDossierFilter: DossierFilter = DossierFilter.ALL,
  val selectedPaths: Set<String> = emptySet(),
  val isLoading: Boolean = true,
  val actionSheetItem: FileEntryItem? = null,
  val renameTarget: FileEntryItem? = null,
  val detailsTarget: FileEntryItem? = null,
  val addToDossierTarget: FileEntryItem? = null,
  val renameDossierTarget: DossierCardUiModel? = null,
  val folderPicker: FolderPickerState? = null,
  val showEmptyTrashDialog: Boolean = false,
  val snackbarEvent: FilesSnackbarEvent? = null,
  val nowEpochMillis: Long = System.currentTimeMillis(),
) {
  val isSelectionMode: Boolean
    get() = selectedPaths.isNotEmpty()

  val activeDossier: DossierCardUiModel?
    get() = activeDossierId?.let { id -> dossiers.firstOrNull { it.id == id } }

  val shouldSuppressBottomChrome: Boolean
    get() = isSelectionMode || activeDossier != null

  val visibleSelectableItems: List<FileEntryItem>
    get() = when {
      activeDossier != null -> filterDossierFiles(activeDossier!!.files, activeDossierFilter)
      activeLens == FilesLens.FOLDERS -> folders + files
      activeLens == FilesLens.TYPES && selectedType != null -> typeFiles
      else -> emptyList()
    }

  val selectedItems: List<FileEntryItem>
    get() = if (selectedPaths.isEmpty()) {
      emptyList()
    } else {
      visibleSelectableItems.filter { it.relativePath in selectedPaths }
    }

  val hasSelectedFiles: Boolean
    get() = selectedItems.any { !it.isDirectory }

  val hasTrashableSelection: Boolean
    get() = selectedItems.any { it.documentId != null }

  val canHandleBack: Boolean
    get() = when {
      isSelectionMode -> true
      activeDossier != null -> true
      activeLens == FilesLens.FOLDERS && !isAtStorageRoot -> true
      activeLens == FilesLens.TYPES && selectedType != null -> true
      else -> false
    }

  val supportsViewToggle: Boolean
    get() = when {
      activeDossier != null -> false
      activeLens == FilesLens.FOLDERS -> true
      activeLens == FilesLens.TYPES -> selectedType != null
      else -> false
    }
}

internal fun filterDossierFiles(
  files: List<FileEntryItem>,
  filter: DossierFilter,
): List<FileEntryItem> = when (filter) {
  DossierFilter.ALL -> files
  DossierFilter.PDFS -> files.filter { it.documentType == DocumentType.PDF }
  DossierFilter.IMAGES -> files.filter { it.documentType == DocumentType.IMAGE }
  DossierFilter.DOWNLOADS -> files.filter { it.relativePath.startsWith("Download/", ignoreCase = true) }
  DossierFilter.DOCUMENTS -> files.filter { it.relativePath.startsWith("Documents/", ignoreCase = true) }
  DossierFilter.WHATSAPP -> files.filter { it.relativePath.contains("whatsapp", ignoreCase = true) }
  DossierFilter.SCREENSHOTS -> files.filter { it.relativePath.contains("Screenshots/", ignoreCase = true) }
}
