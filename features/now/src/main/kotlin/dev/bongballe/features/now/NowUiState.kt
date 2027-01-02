package dev.bongballe.features.now

import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.SearchSuggestion

data class NowDeadlineCardUiModel(
  val insightId: InsightId,
  val title: String,
  val dueDateIso: String,
  val monthShort: String,
  val dayOfMonth: String,
  val relativeDuePhrase: String,
  val documentId: DocumentId,
  val sourceFileName: String,
  val sourceType: DocumentType,
  val contextSnippet: String,
  val isHighlighted: Boolean,
  val sourceSizeBytes: Long = 0L,
  val sourceLastModifiedEpochMillis: Long = 0L,
)

data class NowStorageSavingsUiModel(
  val insightId: InsightId,
  val reclaimableBytes: Long,
  val duplicateGroupCount: Int,
  val staleFileCount: Int,
  val topDuplicateFileName: String? = null,
  val topDuplicateLocations: String? = null,
  val topDuplicateType: DocumentType? = null,
)

data class NowDossierCardUiModel(
  val id: String,
  val name: String,
  val fileCount: Int,
  val isPinned: Boolean,
  val hasActiveAlert: Boolean,
)

data class NowSearchNudgeUiModel(
  val searchableDocumentCount: Int,
  val searchableImageCount: Int,
  val suggestions: List<SearchSuggestion>,
  val deferredCameraCount: Int = 0,
  val pendingOcrModelCount: Int = 0,
  val isCompact: Boolean = false,
) {
  val totalSearchableCount: Int
    get() = searchableDocumentCount + searchableImageCount
}

data class NowSnackbarEvent(val id: Long, val text: String)

data class NowFocusRequest(val id: Long, val insightId: String?)

data class NowImageViewerState(val items: List<SfmImageViewerItem>, val initialKey: String)

data class NowUiState(
  val loaded: Boolean = false,
  val indexProgress: IndexProgress = IndexProgress.Idle,
  val deadlines: List<NowDeadlineCardUiModel> = emptyList(),
  val storageSavings: NowStorageSavingsUiModel? = null,
  val dossiers: List<NowDossierCardUiModel> = emptyList(),
  val searchNudge: NowSearchNudgeUiModel? = null,
  val emptyStateSuggestions: List<SearchSuggestion> = emptyList(),
  val focusInsightId: String? = null,
  val unseenInsightIds: Set<InsightId> = emptySet(),
  val imageViewer: NowImageViewerState? = null,
  val snackbarEvent: NowSnackbarEvent? = null,
) {
  val hasPinnedDossiers: Boolean
    get() = dossiers.any { it.isPinned }

  val hasFeedContent: Boolean
    get() = deadlines.isNotEmpty() ||
      storageSavings != null ||
      dossiers.isNotEmpty()

  val showIndexingEmptyState: Boolean
    get() = loaded &&
      !hasFeedContent &&
      (indexProgress is IndexProgress.Scanning || indexProgress is IndexProgress.Indexing)

  val showIndexStatusCard: Boolean
    get() = if (searchNudge != null) {
      false
    } else {
      when (val progress = indexProgress) {
        is IndexProgress.Scanning,
        is IndexProgress.Indexing,
        is IndexProgress.Failed,
        -> true
        is IndexProgress.Completed -> {
          progress.deferredCameraCount > 0 ||
            progress.pendingOcrModelCount > 0 ||
            (loaded && !hasFeedContent)
        }
        IndexProgress.Idle -> loaded && !hasFeedContent
      }
    }

  val showEmptyState: Boolean
    get() = loaded &&
      !hasFeedContent &&
      !showIndexingEmptyState &&
      searchNudge == null
}
