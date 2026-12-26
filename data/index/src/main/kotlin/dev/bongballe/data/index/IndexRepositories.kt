package dev.bongballe.data.index

import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchHit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

interface SearchRepository {
  /** Fast 0 ms filename/path match for Command Bar Layer 1 while typing. */
  suspend fun instantSearch(query: String, limit: Int = 10): List<DocumentMetadata>

  /** Hybrid semantic (0.7 cosine) + keyword (0.3 BM25) search across indexed chunks. */
  suspend fun search(query: String, limit: Int = 10, minScore: Float = 0.15f): List<SearchHit>
}

interface CleanupRepository {
  suspend fun findDuplicates(): List<DuplicateGroup>

  suspend fun findLargeAndStaleFiles(
    nowEpochMillis: Long,
    minSizeBytes: Long,
    staleDurationMillis: Long,
  ): List<DocumentMetadata>

  suspend fun totalReclaimableBytes(): Long
}

interface InsightRepository {
  fun observeInsights(includeDismissed: Boolean = false): Flow<List<Insight>>
  suspend fun updateStatus(id: InsightId, status: InsightStatus)
  suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long)
}

interface DossierRepository {
  fun observeDossiers(): Flow<List<Dossier>>
  suspend fun renameDossier(id: String, newName: String)
  suspend fun setPinned(id: String, pinned: Boolean)
}

@ContributesBinding(AppScope::class)
@Inject
internal class DefaultSearchRepository(
  private val store: IndexStore,
  private val embedder: TextEmbedder,
  @WithDispatcherType(DispatcherType.DEFAULT) private val defaultContext: CoroutineContext,
) : SearchRepository {

  override suspend fun instantSearch(query: String, limit: Int): List<DocumentMetadata> =
    withContext(defaultContext) {
      val trimmed = query.trim().lowercase(Locale.US)
      if (trimmed.isEmpty() || limit <= 0) return@withContext emptyList()
      store.getAllDocuments()
        .asSequence()
        .map { it.metadata }
        .filter { !it.isTrashed }
        .filter {
          it.displayName.lowercase(Locale.US).contains(trimmed) ||
            it.id.relativePath.lowercase(Locale.US).contains(trimmed)
        }
        .sortedWith(
          compareByDescending<DocumentMetadata> { it.displayName.lowercase(Locale.US).startsWith(trimmed) }
            .thenByDescending { it.lastModifiedEpochMillis },
        )
        .take(limit)
        .toList()
    }

  override suspend fun search(query: String, limit: Int, minScore: Float): List<SearchHit> =
    withContext(defaultContext) {
      val trimmed = query.trim()
      if (trimmed.isEmpty() || limit <= 0) return@withContext emptyList()

      val docsById = store.getAllDocuments()
        .filter { !it.metadata.isTrashed }
        .associateBy { it.metadata.id }
      val chunks = store.getAllChunks().filter { it.chunk.documentId in docsById }
      if (chunks.isEmpty()) return@withContext emptyList()

      val queryVector = embedder.embed(trimmed, EmbeddingTask.RETRIEVAL_QUERY)
      val bm25Scores = Bm25Scorer.scoreNormalized(trimmed, chunks.map { it.chunk.text })

      chunks.mapIndexedNotNull { index, indexedChunk ->
        val doc = docsById[indexedChunk.chunk.documentId] ?: return@mapIndexedNotNull null
        val semantic = VectorMath.cosineSimilarity(queryVector, indexedChunk.vector).coerceAtLeast(0f)
        val keyword = bm25Scores[index]
        val combined = SEMANTIC_WEIGHT * semantic + KEYWORD_WEIGHT * keyword
        if (combined < minScore) return@mapIndexedNotNull null

        SearchHit(
          documentId = doc.metadata.id,
          displayName = doc.metadata.displayName,
          pageNumber = indexedChunk.chunk.pageNumber,
          snippet = indexedChunk.chunk.text.take(MAX_SNIPPET_CHARS),
          score = combined,
          semanticScore = semantic,
          keywordScore = keyword,
        )
      }
        .sortedByDescending { it.score }
        .take(limit)
    }

  private companion object {
    const val SEMANTIC_WEIGHT = 0.7f
    const val KEYWORD_WEIGHT = 0.3f
    const val MAX_SNIPPET_CHARS = 220
  }
}

@ContributesBinding(AppScope::class)
@Inject
internal class DefaultCleanupRepository(
  private val store: IndexStore,
  private val duplicateDetector: DuplicateDetector,
  @WithDispatcherType(DispatcherType.DEFAULT) private val defaultContext: CoroutineContext,
) : CleanupRepository {

  override suspend fun findDuplicates(): List<DuplicateGroup> =
    withContext(defaultContext) {
      duplicateDetector.detect(store.getAllDocuments())
    }

  override suspend fun findLargeAndStaleFiles(
    nowEpochMillis: Long,
    minSizeBytes: Long,
    staleDurationMillis: Long,
  ): List<DocumentMetadata> =
    withContext(defaultContext) {
      store.getAllDocuments()
        .asSequence()
        .map { it.metadata }
        .filter { !it.isTrashed }
        .filter { it.sizeBytes >= minSizeBytes && nowEpochMillis - it.lastModifiedEpochMillis >= staleDurationMillis }
        .sortedByDescending { it.sizeBytes }
        .toList()
    }

  override suspend fun totalReclaimableBytes(): Long =
    findDuplicates().sumOf { it.reclaimableBytes }
}

@ContributesBinding(AppScope::class)
@Inject
internal class DefaultInsightRepository(
  private val store: IndexStore,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : InsightRepository {

  override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> =
    store.observeInsights().map { list ->
      if (includeDismissed) {
        list
      } else {
        list.filter { it.status != InsightStatus.DISMISSED && it.status != InsightStatus.DONE }
      }
    }

  override suspend fun updateStatus(id: InsightId, status: InsightStatus) =
    withContext(ioContext) {
      store.updateInsightStatus(id, status)
    }

  override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) =
    withContext(ioContext) {
      store.markInsightNotified(id, notifiedAtEpochMillis)
    }
}

@ContributesBinding(AppScope::class)
@Inject
internal class DefaultDossierRepository(
  private val store: IndexStore,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : DossierRepository {

  override fun observeDossiers(): Flow<List<Dossier>> = store.observeDossiers()

  override suspend fun renameDossier(id: String, newName: String) =
    withContext(ioContext) {
      require(newName.isNotBlank()) { "Dossier name must not be blank." }
      val updated = store.getAllDossiers().map { dossier ->
        if (dossier.id == id) dossier.copy(name = newName.trim(), isUserRenamed = true) else dossier
      }
      store.replaceDossiers(updated)
    }

  override suspend fun setPinned(id: String, pinned: Boolean) =
    withContext(ioContext) {
      val updated = store.getAllDossiers().map { dossier ->
        if (dossier.id == id) dossier.copy(isPinned = pinned) else dossier
      }
      store.replaceDossiers(updated)
    }
}
