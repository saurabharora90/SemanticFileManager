package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchHit
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface SearchRepository {
  /** Sub-10ms filename, path, and dossier-name search without invoking the embedding model. */
  suspend fun instantSearch(
    query: String,
    limit: Int = DEFAULT_LIMIT,
    dossierId: String? = null,
  ): List<DocumentMetadata>

  /** Hybrid HNSW cosine + BM25 search with per-document deduplication. */
  suspend fun search(
    query: String,
    limit: Int = DEFAULT_LIMIT,
    minScore: Float = DEFAULT_MIN_SCORE,
    dossierId: String? = null,
  ): List<SearchHit>

  /** Reactive searchable inventory counts and personalized on-device query suggestions. */
  fun observeSearchDiscovery(
    maxSuggestions: Int = DEFAULT_SUGGESTION_LIMIT,
  ): Flow<SearchDiscoverySnapshot> = flowOf(SearchDiscoverySnapshot())

  companion object {
    const val DEFAULT_LIMIT = 20
    const val DEFAULT_MIN_SCORE = 0.15f
    const val DEFAULT_SUGGESTION_LIMIT = 4
  }
}

interface CleanupRepository {
  suspend fun findDuplicates(): List<DuplicateGroup>

  suspend fun findLargeAndStaleFiles(
    nowEpochMillis: Long = System.currentTimeMillis(),
    minSizeBytes: Long = DEFAULT_LARGE_FILE_BYTES,
    staleDurationMillis: Long = DEFAULT_STALE_DURATION_MILLIS,
  ): List<DocumentMetadata>

  suspend fun totalReclaimableBytes(): Long

  companion object {
    const val DEFAULT_LARGE_FILE_BYTES = 10L * 1024L * 1024L
    val DEFAULT_STALE_DURATION_MILLIS: Long = TimeUnit.DAYS.toMillis(90)
  }
}

interface InsightRepository {
  fun observeInsights(includeDismissed: Boolean = false): Flow<List<Insight>>
  suspend fun updateStatus(id: InsightId, status: InsightStatus)
  suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long = System.currentTimeMillis())
}

data class DossierLabelContext(val documentTitles: List<String>, val excerpts: List<String>)

interface DossierRepository {
  fun observeDossiers(): Flow<List<Dossier>>
  suspend fun renameDossier(id: String, newName: String)
  suspend fun setPinned(id: String, pinned: Boolean)
  suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier
  suspend fun createDossier(name: String, documentIds: List<DocumentId>): Dossier
  suspend fun addDocumentToDossier(dossierId: String, documentId: DocumentId)
  suspend fun removeDocumentFromDossier(dossierId: String, documentId: DocumentId)
  suspend fun getLabelContext(
    documentIds: List<DocumentId>,
    maxDocs: Int = 6,
    maxCharsPerDoc: Int = 300,
  ): DossierLabelContext
  suspend fun applyEnrichedLabel(id: String, suggestedName: String): Boolean
  suspend fun markEnrichmentAttempted(id: String)
}

interface DocumentCatalogRepository {
  suspend fun getMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata>
}
