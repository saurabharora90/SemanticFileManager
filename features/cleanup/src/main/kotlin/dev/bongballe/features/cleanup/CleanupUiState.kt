package dev.bongballe.features.cleanup

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.InsightId

enum class CleanupFilter(val label: String) {
  All("All"),
  Duplicates("Duplicates"),
  LargeAndOld("Large & old"),
}

data class CleanupMemberUiModel(
  val documentId: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val sizeBytes: Long,
  val sourceLabel: String,
  val isSelectedForTrash: Boolean,
  val isSuggestedKeep: Boolean,
)

data class CleanupDuplicateGroupUiModel(
  val insightId: InsightId,
  val kind: DuplicateKind,
  val title: String,
  val rationale: String,
  val members: List<CleanupMemberUiModel>,
  val isHighlighted: Boolean = false,
) {
  val allSelectedForTrash: Boolean
    get() = members.isNotEmpty() && members.all { it.isSelectedForTrash }
}

data class CleanupLargeFileUiModel(
  val documentId: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val sizeBytes: Long,
  val lastModifiedEpochMillis: Long,
  val sourceLabel: String,
  val isSelectedForTrash: Boolean,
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
  val isBusy: Boolean = false,
  val activeFilter: CleanupFilter = CleanupFilter.All,
  val focusInsightId: String? = null,
  val duplicateGroups: List<CleanupDuplicateGroupUiModel> = emptyList(),
  val largeFiles: List<CleanupLargeFileUiModel> = emptyList(),
  val nowEpochMillis: Long = System.currentTimeMillis(),
  val snackbarQueue: List<CleanupSnackbarEvent> = emptyList(),
) {
  val showFilterChips: Boolean
    get() = duplicateGroups.isNotEmpty() && largeFiles.isNotEmpty()

  val visibleDuplicateGroups: List<CleanupDuplicateGroupUiModel>
    get() = if (activeFilter == CleanupFilter.LargeAndOld) emptyList() else duplicateGroups

  val visibleLargeFiles: List<CleanupLargeFileUiModel>
    get() = if (activeFilter == CleanupFilter.Duplicates) emptyList() else largeFiles

  val selectedCount: Int
    get() = visibleDuplicateGroups.sumOf { group -> group.members.count { it.isSelectedForTrash } } +
      visibleLargeFiles.count { it.isSelectedForTrash }

  val selectedBytes: Long
    get() = visibleDuplicateGroups.sumOf { group ->
      group.members.filter { it.isSelectedForTrash }.sumOf { it.sizeBytes }
    } + visibleLargeFiles.filter { it.isSelectedForTrash }.sumOf { it.sizeBytes }

  val isEmpty: Boolean
    get() = loaded && duplicateGroups.isEmpty() && largeFiles.isEmpty()
}
