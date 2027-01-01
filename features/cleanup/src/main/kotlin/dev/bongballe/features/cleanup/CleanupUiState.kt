package dev.bongballe.features.cleanup

import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.InsightId
import java.io.File

enum class CleanupFilter(val label: String) {
  Duplicates("Duplicates"),
  Similar("Similar"),
  Versions("Versions"),
  LargeAndOld("Large & old"),
}

internal fun DuplicateKind.toCleanupFilter(): CleanupFilter = when (this) {
  DuplicateKind.EXACT -> CleanupFilter.Duplicates
  DuplicateKind.NEAR -> CleanupFilter.Similar
  DuplicateKind.VERSION_CHAIN -> CleanupFilter.Versions
}

internal fun DuplicateKind.matchesCleanupFilter(filter: CleanupFilter): Boolean = toCleanupFilter() == filter

data class CleanupMemberUiModel(
  val documentId: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val sizeBytes: Long,
  val sourceLabel: String,
  val isSelectedForTrash: Boolean,
  val isSuggestedKeep: Boolean,
  val file: File? = null,
  val lastModifiedEpochMillis: Long = 0L,
  val metaText: String = "${formatByteSize(sizeBytes)} · $sourceLabel",
)

data class CleanupDuplicateGroupUiModel(
  val insightId: InsightId,
  val kind: DuplicateKind,
  val title: String,
  val rationale: String,
  val members: List<CleanupMemberUiModel>,
  val isHighlighted: Boolean = false,
  val isBusy: Boolean = false,
) {
  val selectedCount: Int = members.count { it.isSelectedForTrash }

  val selectedBytes: Long = members.sumOf { if (it.isSelectedForTrash) it.sizeBytes else 0L }

  val reclaimableBytes: Long = members.sumOf { if (!it.isSuggestedKeep) it.sizeBytes else 0L }

  val allSelectedForTrash: Boolean = members.isNotEmpty() && selectedCount == members.size

  val ctaLabel: String = when {
    selectedCount == 0 -> "Select copies to move to Trash"
    allSelectedForTrash ->
      "Move all $selectedCount copies to Trash (${formatByteSize(selectedBytes)})"
    selectedCount == 1 -> "Move 1 copy to Trash (${formatByteSize(selectedBytes)})"
    else -> "Move $selectedCount copies to Trash (${formatByteSize(selectedBytes)})"
  }
}

internal fun computeAvailableCleanupFilters(
  duplicateGroups: List<CleanupDuplicateGroupUiModel>,
  largeFiles: List<CleanupLargeFileUiModel>,
): List<CleanupFilter> = buildList {
  var hasExact = false
  var hasSimilar = false
  var hasVersions = false
  for (group in duplicateGroups) {
    when (group.kind) {
      DuplicateKind.EXACT -> hasExact = true
      DuplicateKind.NEAR -> hasSimilar = true
      DuplicateKind.VERSION_CHAIN -> hasVersions = true
    }
    if (hasExact && hasSimilar && hasVersions) break
  }
  if (hasExact) add(CleanupFilter.Duplicates)
  if (hasSimilar) add(CleanupFilter.Similar)
  if (hasVersions) add(CleanupFilter.Versions)
  if (largeFiles.isNotEmpty()) add(CleanupFilter.LargeAndOld)
}

data class CleanupLargeFileUiModel(
  val documentId: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val sizeBytes: Long,
  val lastModifiedEpochMillis: Long,
  val sourceLabel: String,
  val isSelectedForTrash: Boolean,
  val file: File? = null,
  val subtitleText: String? = null,
)

sealed interface CleanupSnackbarEvent {
  val id: Long

  data class Message(override val id: Long, val text: String) : CleanupSnackbarEvent

  data class UndoTrash(
    override val id: Long,
    val trashedItems: List<Pair<DocumentId, String>>,
    val resolvedInsightIds: List<InsightId>,
  ) : CleanupSnackbarEvent
}

sealed interface CleanupImageViewerTarget {
  val initialDocumentId: DocumentId

  data class DuplicateGroup(val insightId: InsightId, override val initialDocumentId: DocumentId) :
    CleanupImageViewerTarget

  data class LargeFiles(override val initialDocumentId: DocumentId) : CleanupImageViewerTarget
}

data class CleanupResolvedImageViewer(
  val items: List<SfmImageViewerItem>,
  val initialKey: String,
  val duplicateInsightId: InsightId?,
  val allSelectedForTrash: Boolean,
)

data class CleanupUiState(
  val loaded: Boolean = false,
  val activeFilter: CleanupFilter = CleanupFilter.Duplicates,
  val focusInsightId: String? = null,
  val duplicateGroups: List<CleanupDuplicateGroupUiModel> = emptyList(),
  val largeFiles: List<CleanupLargeFileUiModel> = emptyList(),
  val imageViewerTarget: CleanupImageViewerTarget? = null,
  val nowEpochMillis: Long = System.currentTimeMillis(),
  val snackbarQueue: List<CleanupSnackbarEvent> = emptyList(),
) {
  val availableFilters: List<CleanupFilter> = computeAvailableCleanupFilters(duplicateGroups, largeFiles)

  val showFilterChips: Boolean = availableFilters.size > 1

  private val filterCounts: Map<CleanupFilter, Int> = buildMap {
    var exact = 0
    var similar = 0
    var versions = 0
    for (group in duplicateGroups) {
      when (group.kind) {
        DuplicateKind.EXACT -> exact++
        DuplicateKind.NEAR -> similar++
        DuplicateKind.VERSION_CHAIN -> versions++
      }
    }
    put(CleanupFilter.Duplicates, exact)
    put(CleanupFilter.Similar, similar)
    put(CleanupFilter.Versions, versions)
    put(CleanupFilter.LargeAndOld, largeFiles.size)
  }

  fun filterCount(filter: CleanupFilter): Int = filterCounts[filter] ?: 0

  val visibleDuplicateGroups: List<CleanupDuplicateGroupUiModel> = when (activeFilter) {
    CleanupFilter.LargeAndOld -> emptyList()
    else -> duplicateGroups.filter { it.kind.matchesCleanupFilter(activeFilter) }
  }

  val visibleLargeFiles: List<CleanupLargeFileUiModel> =
    if (activeFilter == CleanupFilter.LargeAndOld) {
      largeFiles
    } else {
      emptyList()
    }

  val visibleReclaimableBytes: Long = if (visibleDuplicateGroups.isNotEmpty()) {
    visibleDuplicateGroups.sumOf { it.reclaimableBytes }
  } else {
    visibleLargeFiles.sumOf { it.sizeBytes }
  }

  val showBulkDuplicateControls: Boolean =
    activeFilter == CleanupFilter.Duplicates && visibleDuplicateGroups.size >= 2

  val selectedDuplicateCopyCount: Int =
    if (showBulkDuplicateControls) visibleDuplicateGroups.sumOf { it.selectedCount } else 0

  val selectedDuplicateCopyBytes: Long =
    if (showBulkDuplicateControls) visibleDuplicateGroups.sumOf { it.selectedBytes } else 0L

  val bulkHasAllCopiesSelectedGroup: Boolean =
    showBulkDuplicateControls && visibleDuplicateGroups.any { it.allSelectedForTrash }

  val allDefaultDuplicateCopiesSelected: Boolean =
    showBulkDuplicateControls && visibleDuplicateGroups.all { group ->
      group.members.all { it.isSuggestedKeep || it.isSelectedForTrash }
    }

  val selectedLargeCount: Int = visibleLargeFiles.count { it.isSelectedForTrash }

  val selectedLargeBytes: Long = visibleLargeFiles.sumOf { if (it.isSelectedForTrash) it.sizeBytes else 0L }

  val isEmpty: Boolean = loaded && duplicateGroups.isEmpty() && largeFiles.isEmpty()

  val resolvedImageViewer: CleanupResolvedImageViewer? by lazy(LazyThreadSafetyMode.PUBLICATION) {
    when (val target = imageViewerTarget) {
      is CleanupImageViewerTarget.DuplicateGroup -> {
        val group = duplicateGroups.firstOrNull { it.insightId == target.insightId }
        if (group == null) {
          null
        } else {
          val imageItems = group.members
            .filter { FileVisualKind.isInlineImage(it.displayName, it.type) }
            .map { member ->
              SfmImageViewerItem(
                key = member.documentId.relativePath,
                file = member.file,
                displayName = member.displayName,
                subtitle = member.metaText,
                lastModifiedEpochMillis = member.lastModifiedEpochMillis,
                sizeBytes = member.sizeBytes,
                isSelectedForTrash = member.isSelectedForTrash,
              )
            }
          if (imageItems.isEmpty()) {
            null
          } else {
            CleanupResolvedImageViewer(
              items = imageItems,
              initialKey = target.initialDocumentId.relativePath,
              duplicateInsightId = group.insightId,
              allSelectedForTrash = group.allSelectedForTrash,
            )
          }
        }
      }
      is CleanupImageViewerTarget.LargeFiles -> {
        val imageItems = visibleLargeFiles
          .filter { FileVisualKind.isInlineImage(it.displayName, it.type) }
          .map { item ->
            val subtitle = item.subtitleText ?: run {
              val dateText = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
              "${formatByteSize(item.sizeBytes)} · $dateText · ${item.sourceLabel}"
            }
            SfmImageViewerItem(
              key = item.documentId.relativePath,
              file = item.file,
              displayName = item.displayName,
              subtitle = subtitle,
              lastModifiedEpochMillis = item.lastModifiedEpochMillis,
              sizeBytes = item.sizeBytes,
              isSelectedForTrash = item.isSelectedForTrash,
            )
          }
        if (imageItems.isEmpty()) {
          null
        } else {
          CleanupResolvedImageViewer(
            items = imageItems,
            initialKey = target.initialDocumentId.relativePath,
            duplicateInsightId = null,
            allSelectedForTrash = false,
          )
        }
      }
      null -> null
    }
  }
}
