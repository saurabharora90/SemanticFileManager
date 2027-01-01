package dev.bongballe.features.search

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import java.io.File

data class SearchLaunchRequest(
  val id: Long,
  val initialQuery: String = "",
  val dossierId: String? = null,
  val dossierName: String? = null,
)

val SearchLaunchRequestSaver: Saver<SearchLaunchRequest?, Any> = listSaver(
  save = { request ->
    if (request == null) {
      emptyList()
    } else {
      listOf(request.id, request.initialQuery, request.dossierId, request.dossierName)
    }
  },
  restore = { saved ->
    if (saved.size < 4) {
      null
    } else {
      SearchLaunchRequest(
        id = (saved[0] as Number).toLong(),
        initialQuery = saved[1] as String,
        dossierId = saved[2] as String?,
        dossierName = saved[3] as String?,
      )
    }
  },
)

data class SearchResultItemUiModel(
  val documentId: DocumentId,
  val displayName: String,
  val documentType: DocumentType,
  val sourceLabel: String,
  val pageNumber: Int?,
  val snippet: String?,
  val isContentMatch: Boolean,
  val sizeBytes: Long? = null,
  val lastModifiedEpochMillis: Long? = null,
  val file: File? = null,
)

data class SearchComparisonUiState(val isLoading: Boolean = false, val comparison: DocumentComparison? = null)

data class SearchAskUiState(
  val isLoading: Boolean = false,
  val answer: AskAnswer? = null,
  val comparisonState: SearchComparisonUiState = SearchComparisonUiState(),
)

data class SearchImageViewerState(val items: List<SfmImageViewerItem>, val initialKey: String)

data class SearchSnackbarEvent(val id: Long, val text: String)

data class SearchUiState(
  val query: String = "",
  val resultsQuery: String = query,
  val queryRevision: Long = 0L,
  val scopedDossierId: String? = null,
  val scopedDossierName: String? = null,
  val discovery: SearchDiscoverySnapshot = SearchDiscoverySnapshot(),
  val isSearching: Boolean = false,
  val contentHits: List<SearchResultItemUiModel> = emptyList(),
  val instantHits: List<SearchResultItemUiModel> = emptyList(),
  val llmAvailability: LlmAvailability? = null,
  val askState: SearchAskUiState = SearchAskUiState(),
  val imageViewer: SearchImageViewerState? = null,
  val snackbarEvent: SearchSnackbarEvent? = null,
) {
  val trimmedQuery: String
    get() = query.trim()

  val isZeroQuery: Boolean
    get() = trimmedQuery.isEmpty()

  val canAskOnDevice: Boolean
    get() = llmAvailability is LlmAvailability.Ready &&
      trimmedQuery.length >= MIN_ASK_QUERY_LENGTH &&
      contentHits.isNotEmpty()

  val hasAnyResults: Boolean
    get() = contentHits.isNotEmpty() || instantHits.isNotEmpty() || askState.answer != null

  val showNoMatches: Boolean
    get() = !isZeroQuery && !isSearching && !askState.isLoading && !hasAnyResults

  companion object {
    const val MIN_ASK_QUERY_LENGTH = 3
  }
}
