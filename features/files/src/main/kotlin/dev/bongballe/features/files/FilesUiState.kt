package dev.bongballe.features.files

import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.TrashedDocument
import java.io.File

enum class FilesLens(val label: String) {
  FOLDERS("Folders"),
  DOSSIERS("Collections"),
  TYPES("Types"),
  TRASH("Trash"),
}

enum class FilesViewMode {
  LIST,
  GRID,
}

enum class FilesSortOrder(val label: String) {
  NEWEST("Newest"),
  NAME("Name"),
  LARGEST("Largest"),
}

sealed interface DossierFilter {
  val id: String
  val label: String

  data object All : DossierFilter {
    override val id: String = "all"
    override val label: String = "All"
  }

  data class ByType(val category: FileTypeCategory) : DossierFilter {
    override val id: String = "type:${category.name}"
    override val label: String = category.label
  }

  data class BySource(val sourceLabel: String) : DossierFilter {
    override val id: String = "source:$sourceLabel"
    override val label: String = sourceLabel
  }
}

data class BreadcrumbSegment(val label: String, val directory: File)

data class StorageSummary(val freeBytes: Long, val totalBytes: Long) {
  val usedBytes: Long
    get() = (totalBytes - freeBytes).coerceAtLeast(0L)

  val usedFraction: Float
    get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

  val freeLabel: String
    get() = "${formatByteSize(freeBytes)} free"

  val usageLabel: String
    get() = if (totalBytes > 0L) {
      "${formatByteSize(usedBytes)} used of ${formatByteSize(totalBytes)}"
    } else {
      freeLabel
    }
}

enum class FileBadgeKind {
  DEADLINE,
  DUPLICATE,
}

data class FileBadge(val insightId: InsightId, val label: String, val kind: FileBadgeKind)

data class DuplicateSheetMember(
  val documentId: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val sizeBytes: Long,
  val sourceLabel: String,
  val isSelectedForTrash: Boolean,
  val isSuggestedKeep: Boolean,
  val file: File? = null,
  val lastModifiedEpochMillis: Long = 0L,
)

sealed interface ActiveFileInsightSheet {
  val insightId: InsightId

  data class Deadline(
    override val insightId: InsightId,
    val title: String,
    val dueDateIso: String,
    val monthShort: String,
    val dayOfMonth: String,
    val relativeDuePhrase: String,
    val documentId: DocumentId,
    val sourceFileName: String,
    val sourceType: DocumentType,
    val contextSnippet: String,
    val sourceSizeBytes: Long = 0L,
    val sourceLastModifiedEpochMillis: Long = 0L,
  ) : ActiveFileInsightSheet

  data class Duplicate(
    override val insightId: InsightId,
    val kind: DuplicateKind,
    val title: String,
    val rationale: String,
    val members: List<DuplicateSheetMember>,
  ) : ActiveFileInsightSheet {
    val selectedCount: Int
      get() = members.count { it.isSelectedForTrash }

    val selectedBytes: Long
      get() = members.filter { it.isSelectedForTrash }.sumOf { it.sizeBytes }

    val allSelectedForTrash: Boolean
      get() = members.isNotEmpty() && members.all { it.isSelectedForTrash }
  }
}

data class FileEntryItem(
  val file: File,
  val documentId: DocumentId?,
  val name: String,
  val isDirectory: Boolean,
  val documentType: DocumentType,
  val sizeBytes: Long?,
  val childCount: Int?,
  val lastModifiedEpochMillis: Long,
  val parentLabel: String,
  val relativePath: String,
  val badge: FileBadge? = null,
  val dossierName: String? = null,
)

data class DossierDeadlineUi(
  val insightId: InsightId,
  val title: String,
  val dueDateIso: String,
  val badgeLabel: String,
  val contextSnippet: String = "",
)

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

  data class UndoTrash(
    override val id: Long,
    val trashedItems: List<Pair<DocumentId, String>>,
    val resolvedInsightIds: List<InsightId> = emptyList(),
  ) : FilesSnackbarEvent
}

sealed interface FilesImageViewerState {
  val initialKey: String

  data class Collection(
    val items: List<SfmImageViewerItem>,
    override val initialKey: String,
    val formatSubtitlesLazily: Boolean = false,
  ) : FilesImageViewerState

  data class DuplicateSheet(val insightId: InsightId, override val initialKey: String) : FilesImageViewerState
}

data class FilesResolvedImageViewer(
  val items: List<SfmImageViewerItem>,
  val initialKey: String,
  val isDuplicateSheet: Boolean,
  val allSelectedForTrash: Boolean,
  val formatSubtitlesLazily: Boolean = false,
)

data class MergeDossiersState(
  val anchorDossierId: String? = null,
  val selectedIds: List<String> = emptyList(),
  val targetName: String = "",
  val hasEditedName: Boolean = false,
)

data class FilesUiState(
  val activeLens: FilesLens = FilesLens.FOLDERS,
  val viewMode: FilesViewMode = FilesViewMode.GRID,
  val sortOrder: FilesSortOrder = FilesSortOrder.NEWEST,
  val currentDirectory: File? = null,
  val isAtStorageRoot: Boolean = true,
  val breadcrumbs: List<BreadcrumbSegment> = emptyList(),
  val storageSummary: StorageSummary? = null,
  val folders: List<FileEntryItem> = emptyList(),
  val files: List<FileEntryItem> = emptyList(),
  val typeSummaries: List<BucketSummary<FileTypeCategory>> = emptyList(),
  val selectedType: FileTypeCategory? = null,
  val typeFiles: List<FileEntryItem> = emptyList(),
  val isLoadingTypeFiles: Boolean = false,
  val trashedItems: List<TrashedEntryItem> = emptyList(),
  val totalTrashBytes: Long = 0L,
  val dossiers: List<DossierCardUiModel> = emptyList(),
  val activeDossierId: String? = null,
  val activeDossierFilter: DossierFilter = DossierFilter.All,
  val selectedPaths: Set<String> = emptySet(),
  val isLoading: Boolean = true,
  val indexProgress: IndexProgress = IndexProgress.Idle,
  val actionSheetItem: FileEntryItem? = null,
  val activeInsightSheet: ActiveFileInsightSheet? = null,
  val imageViewer: FilesImageViewerState? = null,
  val renameTarget: FileEntryItem? = null,
  val detailsTarget: FileEntryItem? = null,
  val addToDossierTarget: FileEntryItem? = null,
  val renameDossierTarget: DossierCardUiModel? = null,
  val mergeDossiers: MergeDossiersState? = null,
  val deleteDossierTarget: DossierCardUiModel? = null,
  val folderPicker: FolderPickerState? = null,
  val showEmptyTrashDialog: Boolean = false,
  val snackbarEvent: FilesSnackbarEvent? = null,
  val nowEpochMillis: Long = System.currentTimeMillis(),
) {
  val isSelectionMode: Boolean
    get() = selectedPaths.isNotEmpty()

  val isIndexingActive: Boolean
    get() = indexProgress is IndexProgress.Scanning || indexProgress is IndexProgress.Indexing

  val activeDossier: DossierCardUiModel?
    get() = activeDossierId?.let { id -> dossiers.firstOrNull { it.id == id } }

  val canMergeDossiers: Boolean
    get() = dossiers.size >= 2

  val isSubfolderFocus: Boolean
    get() = activeLens == FilesLens.FOLDERS && !isAtStorageRoot && activeDossier == null

  val shouldSuppressBottomChrome: Boolean
    get() = isSelectionMode || activeDossier != null || isSubfolderFocus

  val visibleSelectableItems: List<FileEntryItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
    val dossier = activeDossier
    when {
      dossier != null -> {
        val available = availableDossierFilters(dossier.files)
        val effectiveFilter = if (activeDossierFilter in available) activeDossierFilter else DossierFilter.All
        filterDossierFiles(dossier.files, effectiveFilter)
      }
      activeLens == FilesLens.FOLDERS -> folders + files
      activeLens == FilesLens.TYPES && selectedType != null -> typeFiles
      else -> emptyList()
    }
  }

  val selectedItems: List<FileEntryItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
    if (selectedPaths.isEmpty()) {
      emptyList()
    } else {
      visibleSelectableItems.filter { it.relativePath in selectedPaths }
    }
  }

  val singleSelectedItem: FileEntryItem? by lazy(LazyThreadSafetyMode.PUBLICATION) {
    selectedItems.singleOrNull()
  }

  val hasSelectedFiles: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
    selectedItems.any { !it.isDirectory }
  }

  val hasTrashableSelection: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
    selectedItems.any { it.documentId != null }
  }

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

  val resolvedImageViewer: FilesResolvedImageViewer? by lazy(LazyThreadSafetyMode.PUBLICATION) {
    when (val viewer = imageViewer) {
      is FilesImageViewerState.Collection -> {
        if (viewer.items.isEmpty()) {
          null
        } else {
          FilesResolvedImageViewer(
            items = viewer.items,
            initialKey = viewer.initialKey,
            isDuplicateSheet = false,
            allSelectedForTrash = false,
            formatSubtitlesLazily = viewer.formatSubtitlesLazily,
          )
        }
      }
      is FilesImageViewerState.DuplicateSheet -> {
        val sheet = activeInsightSheet as? ActiveFileInsightSheet.Duplicate
        if (sheet == null || sheet.insightId != viewer.insightId) {
          null
        } else {
          val imageItems = sheet.members
            .filter { FileVisualKind.isInlineImage(it.displayName, it.type) }
            .map { member ->
              SfmImageViewerItem(
                key = member.documentId.relativePath,
                file = member.file,
                displayName = member.displayName,
                subtitle = "${formatByteSize(member.sizeBytes)} · ${member.sourceLabel}",
                lastModifiedEpochMillis = member.lastModifiedEpochMillis,
                sizeBytes = member.sizeBytes,
                isSelected = member.isSelectedForTrash,
              )
            }
          if (imageItems.isEmpty()) {
            null
          } else {
            FilesResolvedImageViewer(
              items = imageItems,
              initialKey = viewer.initialKey,
              isDuplicateSheet = true,
              allSelectedForTrash = sheet.allSelectedForTrash,
            )
          }
        }
      }
      null -> null
    }
  }
}

internal fun formatFilesViewerSubtitle(
  item: SfmImageViewerItem,
  nowEpochMillis: Long,
): String = buildList {
  if (item.sizeBytes > 0L) add(formatByteSize(item.sizeBytes))
  if (item.subtitle.isNotBlank()) add(item.subtitle)
  if (item.lastModifiedEpochMillis > 0L) add(formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis))
}.joinToString(" · ")

internal fun availableDossierFilters(files: List<FileEntryItem>): List<DossierFilter> {
  val filters = mutableListOf<DossierFilter>(DossierFilter.All)
  val typeCounts = files.groupingBy { FileTypeCategory.resolve(it.name, it.documentType) }.eachCount()
  if (typeCounts.size > 1) {
    typeCounts.entries
      .sortedWith(compareByDescending<Map.Entry<FileTypeCategory, Int>> { it.value }.thenBy { it.key.label })
      .forEach { (category, _) -> filters.add(DossierFilter.ByType(category)) }
  }
  val sourceCounts = files
    .map { it.parentLabel.trim() }
    .filter { it.isNotEmpty() }
    .groupingBy { it }
    .eachCount()
  if (sourceCounts.size > 1) {
    sourceCounts.entries
      .sortedWith(
        compareByDescending<Map.Entry<String, Int>> { it.value }
          .thenBy(String.CASE_INSENSITIVE_ORDER) { it.key },
      )
      .forEach { (source, _) -> filters.add(DossierFilter.BySource(source)) }
  }
  return filters
}

internal fun filterDossierFiles(
  files: List<FileEntryItem>,
  filter: DossierFilter,
): List<FileEntryItem> = when (filter) {
  DossierFilter.All -> files
  is DossierFilter.ByType -> files.filter { FileTypeCategory.resolve(it.name, it.documentType) == filter.category }
  is DossierFilter.BySource -> files.filter { it.parentLabel.trim().equals(filter.sourceLabel, ignoreCase = true) }
}

internal fun computeMergedFileCount(selected: List<DossierCardUiModel>): Int {
  val distinctLoaded = selected.flatMap { it.files }.distinctBy { it.relativePath }.size
  // FilesStateProjector always sets fileCount = entries.size; this only applies to abbreviated test fixtures.
  val extraUnloaded = selected.sumOf { (it.fileCount - it.files.size).coerceAtLeast(0) }
  return distinctLoaded + extraUnloaded
}
