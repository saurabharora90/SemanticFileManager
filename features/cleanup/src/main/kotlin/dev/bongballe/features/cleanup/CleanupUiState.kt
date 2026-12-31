package dev.bongballe.features.cleanup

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
  val selectedCount: Int
    get() = members.count { it.isSelectedForTrash }

  val selectedBytes: Long
    get() = members.filter { it.isSelectedForTrash }.sumOf { it.sizeBytes }

  val reclaimableBytes: Long
    get() = members.filterNot { it.isSuggestedKeep }.sumOf { it.sizeBytes }

  val allSelectedForTrash: Boolean
    get() = members.isNotEmpty() && members.all { it.isSelectedForTrash }
}

internal fun computeAvailableCleanupFilters(
  duplicateGroups: List<CleanupDuplicateGroupUiModel>,
  largeFiles: List<CleanupLargeFileUiModel>,
): List<CleanupFilter> = buildList {
  add(CleanupFilter.All)
  if (duplicateGroups.any { it.kind == DuplicateKind.EXACT }) add(CleanupFilter.Exact)
  if (duplicateGroups.any { it.kind == DuplicateKind.NEAR }) add(CleanupFilter.Similar)
  if (duplicateGroups.any { it.kind == DuplicateKind.VERSION_CHAIN }) add(CleanupFilter.Versions)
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

data class CleanupUiState(
  val loaded: Boolean = false,
  val isBusyLargeTrash: Boolean = false,
  val activeFilter: CleanupFilter = CleanupFilter.All,
  val focusInsightId: String? = null,
  val duplicateGroups: List<CleanupDuplicateGroupUiModel> = emptyList(),
  val largeFiles: List<CleanupLargeFileUiModel> = emptyList(),
  val nowEpochMillis: Long = System.currentTimeMillis(),
  val snackbarQueue: List<CleanupSnackbarEvent> = emptyList(),
) {
  val availableFilters: List<CleanupFilter>
    get() = computeAvailableCleanupFilters(duplicateGroups, largeFiles)

  val showFilterChips: Boolean
    get() = availableFilters.size > 2

  fun filterCount(filter: CleanupFilter): Int = when (filter) {
    CleanupFilter.All -> duplicateGroups.size + largeFiles.size
    CleanupFilter.Exact -> duplicateGroups.count { it.kind == DuplicateKind.EXACT }
    CleanupFilter.Similar -> duplicateGroups.count { it.kind == DuplicateKind.NEAR }
    CleanupFilter.Versions -> duplicateGroups.count { it.kind == DuplicateKind.VERSION_CHAIN }
    CleanupFilter.LargeAndOld -> largeFiles.size
  }

  val visibleDuplicateGroups: List<CleanupDuplicateGroupUiModel>
    get() = duplicateGroups.filter { it.kind.matchesCleanupFilter(activeFilter) }

  val visibleLargeFiles: List<CleanupLargeFileUiModel>
    get() = if (activeFilter == CleanupFilter.All || activeFilter == CleanupFilter.LargeAndOld) {
      largeFiles
    } else {
      emptyList()
    }

  val visibleReclaimableBytes: Long
    get() = if (visibleDuplicateGroups.isNotEmpty()) {
      visibleDuplicateGroups.sumOf { it.reclaimableBytes }
    } else {
      visibleLargeFiles.sumOf { it.sizeBytes }
    }

  val selectedLargeCount: Int
    get() = visibleLargeFiles.count { it.isSelectedForTrash }

  val selectedLargeBytes: Long
    get() = visibleLargeFiles.filter { it.isSelectedForTrash }.sumOf { it.sizeBytes }

  val isEmpty: Boolean
    get() = loaded && duplicateGroups.isEmpty() && largeFiles.isEmpty()
}
