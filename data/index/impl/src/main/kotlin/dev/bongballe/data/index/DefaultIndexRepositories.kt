package dev.bongballe.data.index

import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentId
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
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

@ContributesBinding(AppScope::class)
class DefaultSearchRepository
internal constructor(
  private val store: IndexStore,
  private val embedder: TextEmbedder,
  private val ioContext: CoroutineContext,
) : SearchRepository {

  @Inject
  constructor(
    storeHolder: IndexStoreHolder,
    embedder: TextEmbedder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    store = storeHolder.store,
    embedder = embedder,
    ioContext = ioContext,
  )

  override suspend fun instantSearch(query: String, limit: Int): List<DocumentMetadata> =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      val trimmed = query.trim().lowercase(Locale.US)
      if (trimmed.isEmpty() || limit <= 0) return@withContext emptyList()

      val docsById = store.getAllDocuments()
        .map { it.metadata }
        .filter { !it.isTrashed }
        .associateBy { it.id }

      val dossierMatchedIds = store.getAllDossiers()
        .filter { it.name.lowercase(Locale.US).contains(trimmed) }
        .flatMap { it.documentIds }
        .toSet()

      val results = docsById.values
        .filter { doc ->
          doc.displayName.lowercase(Locale.US).contains(trimmed) ||
            doc.id.relativePath.lowercase(Locale.US).contains(trimmed) ||
            doc.id in dossierMatchedIds
        }
        .sortedWith(
          compareByDescending<DocumentMetadata> { it.displayName.lowercase(Locale.US).startsWith(trimmed) }
            .thenByDescending { it.displayName.lowercase(Locale.US).contains(trimmed) }
            .thenByDescending { it.lastModifiedEpochMillis },
        )
        .take(limit)
      logcat(LogPriority.DEBUG) {
        "Instant search: queryLen=${trimmed.length}, results=${results.size}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      results
    }

  override suspend fun search(query: String, limit: Int, minScore: Float): List<SearchHit> =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      val trimmed = query.trim()
      if (trimmed.isEmpty() || limit <= 0) return@withContext emptyList()

      val queryVector = embedder.embed(trimmed, EmbeddingTask.RETRIEVAL_QUERY)
      val oversampleK = maxOf(limit * HNSW_OVERSAMPLE_FACTOR, MIN_HNSW_CANDIDATES)
      val rawCandidates = store.nearestChunks(queryVector, oversampleK)
      if (rawCandidates.isEmpty()) {
        logcat(LogPriority.DEBUG) {
          "Hybrid search: queryLen=${trimmed.length}, raw=0, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        return@withContext emptyList()
      }

      val docsById = HashMap<DocumentId, IndexedDocument>()
      for ((indexedChunk, _) in rawCandidates) {
        val docId = indexedChunk.chunk.documentId
        if (docId !in docsById) {
          val doc = store.getDocument(docId)
          if (doc != null && !doc.metadata.isTrashed) {
            docsById[docId] = doc
          }
        }
      }
      val candidates = rawCandidates.filter { (indexedChunk, _) -> indexedChunk.chunk.documentId in docsById }
      if (candidates.isEmpty()) {
        logcat(LogPriority.DEBUG) {
          "Hybrid search: queryLen=${trimmed.length}, raw=${rawCandidates.size}, nonTrashed=0, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        return@withContext emptyList()
      }

      val bm25Scores = Bm25Scorer.scoreNormalized(trimmed, candidates.map { it.first.chunk.text })

      // Keep highest-scoring chunk per DocumentId so one large PDF cannot crowd out other results.
      val bestPerDocument = LinkedHashMap<DocumentId, SearchHit>()
      candidates.forEachIndexed { index, (indexedChunk, rawCosine) ->
        val doc = docsById[indexedChunk.chunk.documentId] ?: return@forEachIndexed
        val semantic = rawCosine.coerceAtLeast(0f)
        val keyword = bm25Scores[index]
        val combined = SEMANTIC_WEIGHT * semantic + KEYWORD_WEIGHT * keyword
        if (combined >= minScore) {
          val hit = SearchHit(
            documentId = doc.metadata.id,
            displayName = doc.metadata.displayName,
            pageNumber = indexedChunk.chunk.pageNumber,
            snippet = indexedChunk.chunk.text.take(MAX_SNIPPET_CHARS),
            score = combined,
            semanticScore = semantic,
            keywordScore = keyword,
          )
          val prev = bestPerDocument[doc.metadata.id]
          if (prev == null || hit.score > prev.score) {
            bestPerDocument[doc.metadata.id] = hit
          }
        }
      }

      val hits = bestPerDocument.values
        .sortedByDescending { it.score }
        .take(limit)
      logcat(LogPriority.DEBUG) {
        "Hybrid search: queryLen=${trimmed.length}, raw=${rawCandidates.size}, candidates=${candidates.size}, " +
          "hits=${hits.size}, topScore=${hits.firstOrNull()?.score}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      hits
    }

  private companion object {
    const val HNSW_OVERSAMPLE_FACTOR = 4
    const val MIN_HNSW_CANDIDATES = 40
    const val SEMANTIC_WEIGHT = 0.7f
    const val KEYWORD_WEIGHT = 0.3f
    const val MAX_SNIPPET_CHARS = 220
  }
}

@ContributesBinding(AppScope::class)
class DefaultCleanupRepository
internal constructor(
  private val store: IndexStore,
  private val duplicateDetector: DuplicateDetector,
  private val ioContext: CoroutineContext,
) : CleanupRepository {

  @Inject
  constructor(
    storeHolder: IndexStoreHolder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    store = storeHolder.store,
    duplicateDetector = DuplicateDetector(),
    ioContext = ioContext,
  )

  override suspend fun findDuplicates(): List<DuplicateGroup> =
    withContext(ioContext) {
      duplicateDetector.detect(store.getAllDocuments())
    }

  override suspend fun findLargeAndStaleFiles(
    nowEpochMillis: Long,
    minSizeBytes: Long,
    staleDurationMillis: Long,
  ): List<DocumentMetadata> =
    withContext(ioContext) {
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
class DefaultInsightRepository
internal constructor(
  private val store: IndexStore,
  private val ioContext: CoroutineContext,
) : InsightRepository {

  @Inject
  constructor(
    storeHolder: IndexStoreHolder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    store = storeHolder.store,
    ioContext = ioContext,
  )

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
      logcat(LogPriority.DEBUG) { "Updated insight status: id=${id.value}, status=$status" }
    }

  override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) =
    withContext(ioContext) {
      store.markInsightNotified(id, notifiedAtEpochMillis)
    }
}

@ContributesBinding(AppScope::class)
class DefaultDossierRepository
internal constructor(
  private val store: IndexStore,
  private val ioContext: CoroutineContext,
) : DossierRepository {

  @Inject
  constructor(
    storeHolder: IndexStoreHolder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    store = storeHolder.store,
    ioContext = ioContext,
  )

  override fun observeDossiers(): Flow<List<Dossier>> = store.observeDossiers()

  override suspend fun renameDossier(id: String, newName: String) {
    require(newName.isNotBlank()) { "Dossier name must not be blank." }
    withContext(ioContext) {
      store.updateDossiers { existing ->
        existing.map { dossier ->
          if (dossier.id == id) dossier.copy(name = newName.trim(), isUserRenamed = true) else dossier
        }
      }
      logcat(LogPriority.INFO) { "Renamed dossier: id=$id" }
    }
  }

  override suspend fun setPinned(id: String, pinned: Boolean) {
    withContext(ioContext) {
      store.updateDossiers { existing ->
        existing.map { dossier ->
          if (dossier.id == id) dossier.copy(isPinned = pinned) else dossier
        }
      }
      logcat(LogPriority.INFO) { "Updated dossier pin state: id=$id, pinned=$pinned" }
    }
  }

  override suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier {
    require(sourceIds.distinct().size >= 2) { "mergeDossiers requires at least 2 distinct sourceIds." }
    require(targetName.isNotBlank()) { "targetName must not be blank." }
    return withContext(ioContext) {
      val idSet = sourceIds.toSet()
      var mergedResult: Dossier? = null
      store.updateDossiers { existing ->
        val sources = existing.filter { it.id in idSet }
        require(sources.size >= 2) { "Could not find at least 2 dossiers to merge." }
        val combinedDocs = sources.flatMap { it.documentIds }.distinctBy { it.relativePath }
        val merged = Dossier(
          id = sources.first().id,
          name = targetName.trim(),
          documentIds = combinedDocs,
          isPinned = sources.any { it.isPinned },
          isUserRenamed = true,
        )
        mergedResult = merged
        existing.filter { it.id !in idSet } + merged
      }
      val result = requireNotNull(mergedResult)
      logcat(LogPriority.INFO) {
        "Merged dossiers: sources=$sourceIds, targetId=${result.id}, docs=${result.documentIds.size}"
      }
      result
    }
  }

  override suspend fun createDossier(name: String, documentIds: List<DocumentId>): Dossier {
    val trimmed = name.trim()
    require(trimmed.isNotBlank()) { "Dossier name must not be blank." }
    val distinctDocs = documentIds.distinctBy { it.relativePath }
    require(distinctDocs.isNotEmpty()) { "Dossier must contain at least one document." }
    return withContext(ioContext) {
      val created = Dossier(
        id = "dossier-${UUID.randomUUID()}",
        name = trimmed,
        documentIds = distinctDocs,
        isPinned = false,
        isUserRenamed = true,
      )
      store.updateDossiers { existing -> existing + created }
      logcat(LogPriority.INFO) {
        "Created dossier: id=${created.id}, docs=${created.documentIds.size}"
      }
      created
    }
  }

  override suspend fun addDocumentToDossier(dossierId: String, documentId: DocumentId) {
    withContext(ioContext) {
      var added = false
      store.updateDossiers { existing ->
        existing.map { dossier ->
          if (dossier.id == dossierId && dossier.documentIds.none { it == documentId }) {
            added = true
            dossier.copy(documentIds = dossier.documentIds + documentId)
          } else {
            dossier
          }
        }
      }
      logcat(LogPriority.INFO) {
        "Added document to dossier: id=$dossierId, path=${documentId.relativePath}, added=$added"
      }
    }
  }

  override suspend fun removeDocumentFromDossier(dossierId: String, documentId: DocumentId) {
    withContext(ioContext) {
      var removedDossier = false
      store.updateDossiers { existing ->
        existing.mapNotNull { dossier ->
          if (dossier.id != dossierId) {
            dossier
          } else {
            val remaining = dossier.documentIds.filterNot { it == documentId }
            if (remaining.isEmpty()) {
              removedDossier = true
              null
            } else {
              dossier.copy(documentIds = remaining)
            }
          }
        }
      }
      logcat(LogPriority.INFO) {
        "Removed document from dossier: id=$dossierId, path=${documentId.relativePath}, removedDossier=$removedDossier"
      }
    }
  }
}
