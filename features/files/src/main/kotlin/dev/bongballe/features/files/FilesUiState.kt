package dev.bongballe.features.files

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.ScanRoot
import dev.bongballe.libs.model.TrashedDocument
import java.io.File

enum class FilesLens(val label: String) {
  FOLDERS("Folders"),
  DOSSIERS("Dossiers"),
  SOURCES("Sources"),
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

enum class SourceBucket(val label: String, val scanRoots: Set<ScanRoot>) {
  DOWNLOADS("Downloads", setOf(ScanRoot.DOWNLOAD)),
  DOCUMENTS("Documents", setOf(ScanRoot.DOCUMENTS)),
  SCREENSHOTS("Screenshots", setOf(ScanRoot.SCREENSHOTS, ScanRoot.DCIM_SCREENSHOTS)),
  WHATSAPP("WhatsApp", setOf(ScanRoot.WHATSAPP_DOCUMENTS, ScanRoot.WHATSAPP_IMAGES)),
  TELEGRAM("Telegram", setOf(ScanRoot.TELEGRAM_DOCUMENTS, ScanRoot.TELEGRAM_IMAGES)),
}

enum class TypeBucket(val label: String, val documentTypes: Set<DocumentType>) {
  PDFS("PDFs", setOf(DocumentType.PDF)),
  IMAGES("Images", setOf(DocumentType.IMAGE)),
  WORD_DOCS("Word Docs", setOf(DocumentType.DOCX)),
  TEXT_NOTES("Text & Notes", setOf(DocumentType.TEXT, DocumentType.MARKDOWN)),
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

data class BucketSummary<T>(val bucket: T, val fileCount: Int, val totalBytes: Long)

data class TrashedEntryItem(val document: TrashedDocument, val documentType: DocumentType, val daysRemaining: Int)

enum class FolderPickerMode {
  MOVE,
  COPY,
}

data class FolderPickerState(
  val mode: FolderPickerMode,
  val source: FileEntryItem,
  val currentDirectory: File,
  val breadcrumbs: List<BreadcrumbSegment>,
  val subdirectories: List<File>,
  val canConfirmHere: Boolean,
)

sealed interface FilesSnackbarEvent {
  val id: Long

  data class Message(override val id: Long, val text: String) : FilesSnackbarEvent

  data class UndoTrash(override val id: Long, val documentId: DocumentId, val displayName: String) : FilesSnackbarEvent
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
  val sourceSummaries: List<BucketSummary<SourceBucket>> = emptyList(),
  val selectedSource: SourceBucket? = null,
  val sourceFiles: List<FileEntryItem> = emptyList(),
  val typeSummaries: List<BucketSummary<TypeBucket>> = emptyList(),
  val selectedType: TypeBucket? = null,
  val typeFiles: List<FileEntryItem> = emptyList(),
  val trashedItems: List<TrashedEntryItem> = emptyList(),
  val totalTrashBytes: Long = 0L,
  val isLoading: Boolean = true,
  val actionSheetItem: FileEntryItem? = null,
  val renameTarget: FileEntryItem? = null,
  val detailsTarget: FileEntryItem? = null,
  val folderPicker: FolderPickerState? = null,
  val showEmptyTrashDialog: Boolean = false,
  val snackbarEvent: FilesSnackbarEvent? = null,
  val nowEpochMillis: Long = System.currentTimeMillis(),
) {
  val canHandleBack: Boolean
    get() = when {
      activeLens == FilesLens.FOLDERS && !isAtStorageRoot -> true
      activeLens == FilesLens.SOURCES && selectedSource != null -> true
      activeLens == FilesLens.TYPES && selectedType != null -> true
      else -> false
    }

  val supportsViewToggle: Boolean
    get() = when (activeLens) {
      FilesLens.FOLDERS -> true
      FilesLens.SOURCES -> selectedSource != null
      FilesLens.TYPES -> selectedType != null
      FilesLens.DOSSIERS, FilesLens.TRASH -> false
    }
}
