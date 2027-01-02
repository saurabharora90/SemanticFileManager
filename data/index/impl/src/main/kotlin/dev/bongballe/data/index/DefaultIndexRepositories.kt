package dev.bongballe.data.index

import dev.bongballe.data.embedding.EmbedderResolution
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchHit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.util.Locale
import java.util.UUID
import java.util.regex.Pattern
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@ContributesBinding(AppScope::class)
class DefaultSearchRepository
internal constructor(
  private val store: IndexStore,
  private val embedder: TextEmbedder,
  private val ioContext: CoroutineContext,
  private val discoveryDebounceMillis: Long = DEFAULT_DISCOVERY_DEBOUNCE_MILLIS,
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
    discoveryDebounceMillis = DEFAULT_DISCOVERY_DEBOUNCE_MILLIS,
  )

  override suspend fun instantSearch(
    query: String,
    limit: Int,
    dossierId: String?,
  ): List<DocumentMetadata> =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      val trimmed = query.trim().lowercase(Locale.ROOT)
      if (trimmed.isEmpty() || limit <= 0) return@withContext emptyList()

      val allowedIds = resolveDossierDocumentIds(dossierId)
      if (allowedIds != null && allowedIds.isEmpty()) return@withContext emptyList()

      val docsById = store.getAllDocumentMetadata()
        .filter { !it.isTrashed && (allowedIds == null || it.id in allowedIds) }
        .associateBy { it.id }
      if (docsById.isEmpty()) return@withContext emptyList()

      val dossierMatchedIds = if (dossierId == null) {
        store.getAllDossiers()
          .filter { it.name.lowercase(Locale.ROOT).contains(trimmed) }
          .flatMap { it.documentIds }
          .toSet()
      } else {
        emptySet()
      }

      val results = docsById.values
        .filter { doc ->
          doc.displayName.lowercase(Locale.ROOT).contains(trimmed) ||
            doc.id.relativePath.lowercase(Locale.ROOT).contains(trimmed) ||
            doc.id in dossierMatchedIds
        }
        .sortedWith(
          compareByDescending<DocumentMetadata> { it.displayName.lowercase(Locale.ROOT).startsWith(trimmed) }
            .thenByDescending { it.displayName.lowercase(Locale.ROOT).contains(trimmed) }
            .thenByDescending { it.lastModifiedEpochMillis },
        )
        .take(limit)
      logcat(LogPriority.DEBUG) {
        "Instant search: queryLen=${trimmed.length}, scoped=${dossierId != null}, results=${results.size}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      results
    }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun search(
    query: String,
    limit: Int,
    minScore: Float,
    dossierId: String?,
  ): List<SearchHit> =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      val trimmed = query.trim()
      if (trimmed.isEmpty() || limit <= 0) return@withContext emptyList()

      val allowedIds = resolveDossierDocumentIds(dossierId)
      if (allowedIds != null && allowedIds.isEmpty()) return@withContext emptyList()

      val docsById = store.getAllDocumentMetadata()
        .filter { !it.isTrashed && (allowedIds == null || it.id in allowedIds) }
        .associateBy { it.id }
      if (docsById.isEmpty()) return@withContext emptyList()

      val oversampleK = maxOf(limit * HNSW_OVERSAMPLE_FACTOR, MIN_HNSW_CANDIDATES)
      val vectorOversampleK = if (allowedIds != null) {
        maxOf(oversampleK * 2, MIN_SCOPED_HNSW_CANDIDATES)
      } else {
        oversampleK
      }
      val queryTerms = Bm25Scorer.extractQueryTerms(trimmed)
      val keywordBestByDoc = rankKeywordCandidates(trimmed, queryTerms, docsById, oversampleK, allowedIds, minScore)

      val fingerprint = store.readFingerprint()
      val vectorBestByDoc: Map<DocumentId, RankedCandidate>
      val vectorRan: Boolean
      if (fingerprint?.embedderSignature != null) {
        val vectorResult = try {
          when (val resolution = embedder.resolveDescriptor(allowDownload = false)) {
            is EmbedderResolution.Ready -> {
              val desc = resolution.descriptor
              if (desc.modelSignature == fingerprint.embedderSignature &&
                desc.dimension == fingerprint.embeddingDimension
              ) {
                rankVectorCandidates(trimmed, docsById, vectorOversampleK) to true
              } else {
                emptyMap<DocumentId, RankedCandidate>() to false
              }
            }
            EmbedderResolution.Unavailable,
            is EmbedderResolution.TransientError,
            -> emptyMap<DocumentId, RankedCandidate>() to false
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (qe: EmbeddingQuotaExceededException) {
          logcat(LogPriority.WARN) { "Search degrading to BM25 after quota exceeded: ${qe.message}" }
          emptyMap<DocumentId, RankedCandidate>() to false
        } catch (e: Exception) {
          logcat(LogPriority.WARN) { "Search degrading to BM25 after embedder failure: ${e.asLog()}" }
          emptyMap<DocumentId, RankedCandidate>() to false
        }
        vectorBestByDoc = vectorResult.first
        vectorRan = vectorResult.second
      } else {
        vectorBestByDoc = emptyMap()
        vectorRan = false
      }

      val hits = fuseWithRrf(
        docsById = docsById,
        queryTerms = queryTerms,
        keywordRanked = keywordBestByDoc,
        vectorRanked = vectorBestByDoc,
        vectorRan = vectorRan,
        minScore = minScore,
        limit = limit,
      )
      logcat(LogPriority.DEBUG) {
        "Hybrid RRF search: queryLen=${trimmed.length}, scoped=${dossierId != null}, vectorRan=$vectorRan, " +
          "kw=${keywordBestByDoc.size}, vec=${vectorBestByDoc.size}, hits=${hits.size}, " +
          "topScore=${hits.firstOrNull()?.score}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      hits
    }

  private fun resolveDossierDocumentIds(dossierId: String?): Set<DocumentId>? {
    if (dossierId == null) return null
    return store.getAllDossiers()
      .firstOrNull { it.id == dossierId }
      ?.documentIds
      ?.toSet()
      ?: emptySet()
  }

  private fun rankKeywordCandidates(
    query: String,
    terms: List<String>,
    docsById: Map<DocumentId, DocumentMetadata>,
    oversampleK: Int,
    allowedDocIds: Set<DocumentId>?,
    minScore: Float,
  ): Map<DocumentId, RankedCandidate> {
    if (terms.isEmpty()) return emptyMap()

    val filenameMatchedIds = docsById.values
      .filter { doc ->
        val lowerName = doc.displayName.lowercase(Locale.ROOT)
        terms.any { term -> term in lowerName }
      }
      .map { it.id }
      .toSet()

    val candidateChunks = store.findKeywordCandidateChunks(
      terms = terms,
      matchingDocIds = filenameMatchedIds,
      maxResults = MAX_KEYWORD_CANDIDATE_CHUNKS,
      allowedDocIds = allowedDocIds,
    ).filter { it.documentId in docsById }
    if (candidateChunks.isEmpty()) return emptyMap()

    val bm25Input = candidateChunks.map { chunk ->
      val name = docsById[chunk.documentId]?.displayName.orEmpty()
      "$name ${chunk.text}"
    }
    val totalCorpusChunks = store.totalChunkCount().coerceAtLeast(candidateChunks.size.toLong()).toInt()
    val scores = Bm25Scorer.scoreNormalized(query, bm25Input, totalCorpusDocs = totalCorpusChunks)
    val keywordThreshold = minOf(MIN_KEYWORD_BM25, minScore)
    val bestByDoc = HashMap<DocumentId, Pair<ChunkText, Float>>()
    candidateChunks.forEachIndexed { index, chunk ->
      val score = scores[index]
      if (score > 0f && score >= keywordThreshold) {
        val docId = chunk.documentId
        val prev = bestByDoc[docId]
        if (prev == null || score > prev.second) {
          bestByDoc[docId] = chunk to score
        }
      }
    }
    return bestByDoc.entries
      .sortedByDescending { it.value.second }
      .take(oversampleK)
      .mapIndexed { idx, entry ->
        entry.key to RankedCandidate(
          rank = idx + 1,
          pageNumber = entry.value.first.pageNumber,
          text = entry.value.first.text,
          score = entry.value.second,
        )
      }
      .toMap()
  }

  private suspend fun rankVectorCandidates(
    query: String,
    docsById: Map<DocumentId, DocumentMetadata>,
    oversampleK: Int,
  ): Map<DocumentId, RankedCandidate> {
    val queryVector = embedder.embed(query, EmbeddingTask.RETRIEVAL_QUERY)
    val rawCandidates = store.nearestChunks(queryVector, oversampleK)
    val bestByDoc = HashMap<DocumentId, Pair<ChunkText, Float>>()
    for ((chunkText, rawCosine) in rawCandidates) {
      val docId = chunkText.documentId
      if (docId in docsById && rawCosine >= MIN_VECTOR_COSINE) {
        val prev = bestByDoc[docId]
        if (prev == null || rawCosine > prev.second) {
          bestByDoc[docId] = chunkText to rawCosine
        }
      }
    }
    return bestByDoc.entries
      .sortedByDescending { it.value.second }
      .mapIndexed { idx, entry ->
        entry.key to RankedCandidate(
          rank = idx + 1,
          pageNumber = entry.value.first.pageNumber,
          text = entry.value.first.text,
          score = entry.value.second,
        )
      }
      .toMap()
  }

  private fun fuseWithRrf(
    docsById: Map<DocumentId, DocumentMetadata>,
    queryTerms: List<String>,
    keywordRanked: Map<DocumentId, RankedCandidate>,
    vectorRanked: Map<DocumentId, RankedCandidate>,
    vectorRan: Boolean,
    minScore: Float,
    limit: Int,
  ): List<SearchHit> {
    val unionIds = LinkedHashSet<DocumentId>(keywordRanked.size + vectorRanked.size).apply {
      addAll(keywordRanked.keys)
      addAll(vectorRanked.keys)
    }
    if (unionIds.isEmpty()) return emptyList()

    val nonEmptyTerms = queryTerms.filter { it.isNotEmpty() }
    val queryPattern = if (nonEmptyTerms.isEmpty()) {
      null
    } else {
      val alternation = nonEmptyTerms
        .distinct()
        .sortedByDescending { it.length }
        .joinToString("|") { Pattern.quote(it) }
      Pattern.compile(alternation, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    }

    val maxRrf = if (vectorRan) 2f / (RRF_K + 1) else 1f / (RRF_K + 1)
    return unionIds.mapNotNull { docId ->
      val doc = docsById[docId] ?: return@mapNotNull null
      val kw = keywordRanked[docId]
      val vec = vectorRanked[docId]
      val strongestUnderlying = maxOf(kw?.score ?: 0f, vec?.score ?: 0f)
      val rrfRaw = (vec?.let { 1f / (RRF_K + it.rank) } ?: 0f) +
        (kw?.let { 1f / (RRF_K + it.rank) } ?: 0f)
      val normalizedScore = (rrfRaw / maxRrf).coerceIn(0f, 1f)
      if (normalizedScore < minScore || strongestUnderlying < minScore) {
        null
      } else {
        val snippetSource = when {
          vec != null && kw != null -> if (vec.score > kw.score) vec else kw
          kw != null -> kw
          vec != null -> vec
          else -> return@mapNotNull null
        }
        SearchHit(
          documentId = doc.id,
          displayName = doc.displayName,
          pageNumber = snippetSource.pageNumber,
          snippet = buildCenteredSnippet(snippetSource.text, queryPattern, MAX_SNIPPET_CHARS),
          score = normalizedScore,
          semanticScore = vec?.score ?: 0f,
          keywordScore = kw?.score ?: 0f,
          documentType = doc.type,
        )
      }
    }.sortedWith(
      compareByDescending<SearchHit> { it.score }
        .thenByDescending { it.semanticScore + it.keywordScore },
    ).take(limit)
  }

  private fun buildCenteredSnippet(text: String, queryPattern: Pattern?, maxChars: Int): String {
    if (text.length <= maxChars) return text
    val matcher = queryPattern?.matcher(text)
    if (matcher == null || !matcher.find()) {
      val budget = (maxChars - 1).coerceAtLeast(1)
      var end = budget.coerceAtMost(text.length)
      val prevSpace = text.lastIndexOf(' ', end)
      if (prevSpace > end / 2) end = prevSpace
      end = snapBeforeSplitSurrogate(text, end)
      return text.substring(0, end).trimEnd() + "…"
    }

    val bestStart = matcher.start()
    val matchEnd = matcher.end().coerceAtMost(text.length)
    val budget = (maxChars - 2).coerceAtLeast(1)
    val center = (bestStart + matchEnd) / 2
    var start = (center - budget / 2).coerceAtLeast(0)
    var end = (start + budget).coerceAtMost(text.length)
    if (end == text.length) {
      start = (end - budget).coerceAtLeast(0)
    }
    if (start > 0) {
      val nextSpace = text.indexOf(' ', start)
      if (nextSpace in start until bestStart) start = nextSpace + 1
      start = snapAfterSplitSurrogate(text, start)
    }
    if (end < text.length) {
      val prevSpace = text.lastIndexOf(' ', end)
      if (prevSpace > matchEnd) end = prevSpace
      end = snapBeforeSplitSurrogate(text, end)
    }
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    return prefix + text.substring(start, end).trim() + suffix
  }

  private fun snapAfterSplitSurrogate(text: String, index: Int): Int =
    if (index in 1 until text.length &&
      Character.isLowSurrogate(text[index]) &&
      Character.isHighSurrogate(text[index - 1])
    ) {
      index + 1
    } else {
      index
    }

  private fun snapBeforeSplitSurrogate(text: String, index: Int): Int =
    if (index in 1 until text.length &&
      Character.isLowSurrogate(text[index]) &&
      Character.isHighSurrogate(text[index - 1])
    ) {
      index - 1
    } else {
      index
    }

  @OptIn(ExperimentalCoroutinesApi::class)
  override fun observeSearchDiscovery(maxSuggestions: Int): Flow<SearchDiscoverySnapshot> =
    store.observeIndexChanges()
      .debounceAfterFirst(discoveryDebounceMillis)
      .mapLatest {
        withContext(ioContext) {
          computeSearchDiscovery(maxSuggestions)
        }
      }
      .distinctUntilChanged()

  @OptIn(FlowPreview::class)
  private fun <T> Flow<T>.debounceAfterFirst(timeoutMillis: Long): Flow<T> {
    if (timeoutMillis <= 0L) return this
    return flow {
      var isFirst = true
      debounce {
        if (isFirst) {
          isFirst = false
          0L
        } else {
          timeoutMillis
        }
      }.collect(::emit)
    }
  }

  private fun computeSearchDiscovery(maxSuggestions: Int): SearchDiscoverySnapshot {
    val startMark = TimeSource.Monotonic.markNow()
    val allDocs = store.getAllDocumentMetadata()
    val indexed = allDocs.filter {
      !it.isTrashed && it.extractionStatus == ExtractionStatus.INDEXED
    }
    val textDocs = indexed.filter {
      it.type == DocumentType.PDF ||
        it.type == DocumentType.DOCX ||
        it.type == DocumentType.TEXT ||
        it.type == DocumentType.MARKDOWN
    }
    val indexedImages = indexed.filter { it.type == DocumentType.IMAGE }
    val chunkedImageIds = store.getDocumentIdsWithChunks(indexedImages.mapTo(HashSet()) { it.id })
    val searchableImages = indexedImages.filter { it.id in chunkedImageIds }

    if (maxSuggestions <= 0) {
      val snapshot = SearchDiscoverySnapshot(
        searchableDocumentCount = textDocs.size,
        searchableImageCount = searchableImages.size,
        suggestions = emptyList(),
      )
      logcat(LogPriority.DEBUG) {
        "Search discovery counts refreshed: docs=${snapshot.searchableDocumentCount}, " +
          "images=${snapshot.searchableImageCount}, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      return snapshot
    }

    val dossiers = store.getAllDossiers()
    val sampleImageIds = searchableImages
      .asSequence()
      .sortedByDescending { it.lastModifiedEpochMillis }
      .take(MAX_DISCOVERY_SAMPLE_IMAGES)
      .map { it.id }
      .toSet()
    val sampleTextIds = textDocs
      .asSequence()
      .sortedByDescending { it.lastModifiedEpochMillis }
      .take(MAX_DISCOVERY_SAMPLE_TEXT_DOCS)
      .map { it.id }
      .toSet()
    val sampledChunks = store.getLeadingChunkTextsForDocuments(
      ids = sampleImageIds + sampleTextIds,
      maxChunksPerDoc = DISCOVERY_CHUNKS_PER_DOC,
    )
    val snapshot = SearchSuggestionBuilder.build(
      documents = allDocs,
      dossiers = dossiers,
      leadingChunks = sampledChunks,
      maxSuggestions = maxSuggestions,
      imageIdsWithText = chunkedImageIds,
    )
    logcat(LogPriority.DEBUG) {
      "Search discovery refreshed: docs=${snapshot.searchableDocumentCount}, " +
        "images=${snapshot.searchableImageCount}, suggestions=${snapshot.suggestions.size}, " +
        "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    return snapshot
  }

  private data class RankedCandidate(val rank: Int, val pageNumber: Int, val text: String, val score: Float)

  private companion object {
    const val HNSW_OVERSAMPLE_FACTOR = 4
    const val MIN_HNSW_CANDIDATES = 40
    const val MIN_SCOPED_HNSW_CANDIDATES = 80
    const val MAX_KEYWORD_CANDIDATE_CHUNKS = 500
    const val RRF_K = 60
    const val MIN_KEYWORD_BM25 = 0.15f
    const val MIN_VECTOR_COSINE = 0.20f
    const val MAX_SNIPPET_CHARS = 600
    const val MAX_DISCOVERY_SAMPLE_IMAGES = 20
    const val MAX_DISCOVERY_SAMPLE_TEXT_DOCS = 20
    const val DISCOVERY_CHUNKS_PER_DOC = 2
    const val DEFAULT_DISCOVERY_DEBOUNCE_MILLIS = 350L
  }
}

internal fun duplicateInsightId(group: DuplicateGroup): InsightId {
  val sortedPaths = group.members.map { it.id.relativePath }.sorted().joinToString("|")
  return InsightId("dup:${group.kind.name}:$sortedPaths")
}

@ContributesBinding(AppScope::class)
class DefaultCleanupRepository
internal constructor(
  private val store: IndexStore,
  private val ioContext: CoroutineContext,
) : CleanupRepository {

  @Inject
  constructor(
    storeHolder: IndexStoreHolder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    store = storeHolder.store,
    ioContext = ioContext,
  )

  override suspend fun findLargeAndStaleFiles(
    nowEpochMillis: Long,
    minSizeBytes: Long,
    staleDurationMillis: Long,
  ): List<DocumentMetadata> =
    withContext(ioContext) {
      store.getAllDocumentMetadata()
        .asSequence()
        .filter { !it.isTrashed }
        .filter { it.sizeBytes >= minSizeBytes && nowEpochMillis - it.lastModifiedEpochMillis >= staleDurationMillis }
        .sortedByDescending { it.sizeBytes }
        .toList()
    }
}

@ContributesBinding(AppScope::class)
class DefaultDocumentCatalogRepository
internal constructor(
  private val store: IndexStore,
  private val ioContext: CoroutineContext,
) : DocumentCatalogRepository {

  @Inject
  constructor(
    storeHolder: IndexStoreHolder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    store = storeHolder.store,
    ioContext = ioContext,
  )

  override suspend fun getMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata> =
    withContext(ioContext) {
      store.getDocumentMetadataByIds(ids)
    }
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

  override suspend fun markInsightsSeen(ids: Collection<InsightId>) {
    if (ids.isEmpty()) return
    withContext(ioContext) {
      store.markInsightsSeen(ids)
      logcat(LogPriority.DEBUG) { "Marked insights seen: requested=${ids.size}" }
    }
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
          if (dossier.id == id) {
            dossier.copy(
              name = newName.trim(),
              isUserRenamed = true,
              isLlmLabeled = false,
              enrichmentAttempted = false,
            )
          } else {
            dossier
          }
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
    val orderedIds = sourceIds.distinct()
    require(orderedIds.size >= 2) { "mergeDossiers requires at least 2 distinct sourceIds." }
    require(targetName.isNotBlank()) { "targetName must not be blank." }
    return withContext(ioContext) {
      val idSet = orderedIds.toSet()
      var mergedResult: Dossier? = null
      store.updateDossiers { existing ->
        val existingById = existing.associateBy { it.id }
        val sources = orderedIds.mapNotNull { existingById[it] }
        require(sources.size == orderedIds.size) { "Could not find all dossiers to merge." }
        val combinedDocs = sources.flatMap { it.documentIds }.distinctBy { it.relativePath }
        val combinedDocSet = combinedDocs.toSet()
        val remainingExclusions = sources.flatMapTo(mutableSetOf()) { it.excludedDocumentIds } - combinedDocSet
        val merged = Dossier(
          id = sources.first().id,
          name = targetName.trim(),
          documentIds = combinedDocs,
          isPinned = sources.any { it.isPinned },
          isUserRenamed = true,
          isUserEdited = true,
          excludedDocumentIds = remainingExclusions,
        )
        mergedResult = merged
        existing.filter { it.id !in idSet } + merged
      }
      val result = requireNotNull(mergedResult)
      logcat(LogPriority.INFO) {
        "Merged dossiers: sources=$orderedIds, targetId=${result.id}, docs=${result.documentIds.size}"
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
          if (dossier.id == dossierId &&
            (dossier.documentIds.none { it == documentId } || documentId in dossier.excludedDocumentIds)
          ) {
            added = dossier.documentIds.none { it == documentId }
            val nextDocs = if (added) dossier.documentIds + documentId else dossier.documentIds
            dossier.copy(
              documentIds = nextDocs,
              isUserEdited = true,
              excludedDocumentIds = dossier.excludedDocumentIds - documentId,
            )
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
              dossier.copy(
                documentIds = remaining,
                isUserEdited = true,
                excludedDocumentIds = dossier.excludedDocumentIds + documentId,
              )
            }
          }
        }
      }
      logcat(LogPriority.INFO) {
        "Removed document from dossier: id=$dossierId, path=${documentId.relativePath}, removedDossier=$removedDossier"
      }
    }
  }

  override suspend fun getLabelContext(
    documentIds: List<DocumentId>,
    maxDocs: Int,
    maxCharsPerDoc: Int,
  ): DossierLabelContext = withContext(ioContext) {
    val limitedIds = documentIds.take(maxDocs.coerceAtLeast(0))
    if (limitedIds.isEmpty()) return@withContext DossierLabelContext(emptyList(), emptyList())
    val idSet = limitedIds.toSet()
    val metaById = store.getDocumentMetadataByIds(idSet)
    val leadingById = store.getLeadingChunkTextsForDocuments(idSet, maxChunksPerDoc = 2)
    val maxChars = maxCharsPerDoc.coerceAtLeast(0)
    val titles = mutableListOf<String>()
    val excerpts = mutableListOf<String>()
    for (docId in limitedIds) {
      val title = metaById[docId]?.displayName ?: docId.relativePath.substringAfterLast('/')
      if (title.isNotBlank()) titles.add(title)
      val excerpt = leadingById[docId]
        ?.firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.take(maxChars)
      if (!excerpt.isNullOrBlank()) excerpts.add(excerpt)
    }
    DossierLabelContext(documentTitles = titles, excerpts = excerpts)
  }

  override suspend fun applyEnrichedLabel(id: String, suggestedName: String): Boolean {
    val trimmed = suggestedName.trim()
    if (trimmed.isBlank()) return false
    return withContext(ioContext) {
      var updated = false
      store.updateDossiers { existing ->
        existing.map { dossier ->
          if (dossier.id == id && !dossier.isUserRenamed) {
            updated = true
            dossier.copy(name = trimmed, isLlmLabeled = true, enrichmentAttempted = true)
          } else {
            dossier
          }
        }
      }
      logcat(LogPriority.INFO) { "Applied enriched dossier label: id=$id, updated=$updated" }
      updated
    }
  }

  override suspend fun markEnrichmentAttempted(id: String) {
    withContext(ioContext) {
      store.updateDossiers { existing ->
        existing.map { dossier ->
          if (dossier.id == id && !dossier.isUserRenamed && !dossier.isLlmLabeled) {
            dossier.copy(enrichmentAttempted = true)
          } else {
            dossier
          }
        }
      }
      logcat(LogPriority.DEBUG) { "Marked dossier enrichment attempted: id=$id" }
    }
  }
}
