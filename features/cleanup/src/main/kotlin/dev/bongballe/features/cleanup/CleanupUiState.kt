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
  All("All"),
  Exact("Exact"),
  Similar("Similar"),
  Versions("Versions"),
  LargeAndOld("Large & old"),
}

internal fun DuplicateKind.matchesCleanupFilter(filter: CleanupFilter): Boolean = when (filter) {
  CleanupFilter.All -> true
  CleanupFilter.Exact -> this == DuplicateKind.EXACT
  CleanupFilter.Similar -> this == DuplicateKind.NEAR
  CleanupFilter.Versions -> this == DuplicateKind.VERSION_CHAIN
  CleanupFilter.LargeAndOld -> false
}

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
  add(CleanupFilter.All)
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
  if (hasExact) add(CleanupFilter.Exact)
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
  val isBusyLargeTrash: Boolean = false,
  val activeFilter: CleanupFilter = CleanupFilter.All,
  val focusInsightId: String? = null,
  val duplicateGroups: List<CleanupDuplicateGroupUiModel> = emptyList(),
  val largeFiles: List<CleanupLargeFileUiModel> = emptyList(),
  val imageViewerTarget: CleanupImageViewerTarget? = null,
  val nowEpochMillis: Long = System.currentTimeMillis(),
  val snackbarQueue: List<CleanupSnackbarEvent> = emptyList(),
) {
  val availableFilters: List<CleanupFilter> = computeAvailableCleanupFilters(duplicateGroups, largeFiles)

  val showFilterChips: Boolean = availableFilters.size > 2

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
    put(CleanupFilter.All, duplicateGroups.size + largeFiles.size)
    put(CleanupFilter.Exact, exact)
    put(CleanupFilter.Similar, similar)
    put(CleanupFilter.Versions, versions)
    put(CleanupFilter.LargeAndOld, largeFiles.size)
  }

  fun filterCount(filter: CleanupFilter): Int = filterCounts[filter] ?: 0

  val visibleDuplicateGroups: List<CleanupDuplicateGroupUiModel> = when (activeFilter) {
    CleanupFilter.All -> duplicateGroups
    CleanupFilter.LargeAndOld -> emptyList()
    else -> duplicateGroups.filter { it.kind.matchesCleanupFilter(activeFilter) }
  }

  val visibleLargeFiles: List<CleanupLargeFileUiModel> =
    if (activeFilter == CleanupFilter.All || activeFilter == CleanupFilter.LargeAndOld) {
      largeFiles
    } else {
      emptyList()
    }

  val visibleReclaimableBytes: Long = if (visibleDuplicateGroups.isNotEmpty()) {
    visibleDuplicateGroups.sumOf { it.reclaimableBytes }
  } else {
    visibleLargeFiles.sumOf { it.sizeBytes }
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
