package dev.bongballe.data.index

import android.content.Context
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.objectbox.Box
import io.objectbox.BoxStore
import io.objectbox.kotlin.boxFor
import io.objectbox.query.QueryBuilder
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.logcat

/**
 * Metro `@SingleIn(AppScope::class)` holder for the module-internal [ObjectBoxIndexStore], keeping
 * [IndexStore] and ObjectBox entities `internal` while sharing one store instance per `AppGraph`.
 */
@SingleIn(AppScope::class)
@Inject
class IndexStoreHolder(context: Context, @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext) :
  Closeable {
  internal val store: IndexStore = ObjectBoxIndexStore(context, ioContext)

  override fun close() {
    (store as? Closeable)?.close()
  }
}

/**
 * ObjectBox HNSW (`COSINE`) implementation of [IndexStore].
 *
 * Uses `MyObjectBox.builder().androidContext(context)` in production and
 * `MyObjectBox.builder().baseDirectory(dir)` in JVM tests.
 */
internal class ObjectBoxIndexStore private constructor(
  private val boxStoreFactory: () -> BoxStore,
  private val ioContext: CoroutineContext,
) : IndexStore,
  Closeable {

  constructor(
    context: Context,
    ioContext: CoroutineContext = Dispatchers.IO,
  ) : this(
    boxStoreFactory = {
      MyObjectBox.builder()
        .androidContext(context.applicationContext)
        .name(STORE_NAME)
        .build()
    },
    ioContext = ioContext,
  )

  internal constructor(
    baseDirectory: File,
    ioContext: CoroutineContext = Dispatchers.IO,
  ) : this(
    boxStoreFactory = {
      MyObjectBox.builder()
        .baseDirectory(baseDirectory)
        .build()
    },
    ioContext = ioContext,
  )

  private val lazyBoxStore: Lazy<BoxStore> = lazy {
    boxStoreFactory().also {
      logcat(LogPriority.INFO) { "Opened ObjectBoxIndexStore" }
    }
  }
  private val boxStore: BoxStore
    get() = lazyBoxStore.value

  private val json = Json { ignoreUnknownKeys = true }
  private val fingerprintBox: Box<FingerprintEntity> by lazy { boxStore.boxFor() }
  private val documentBox: Box<DocumentEntity> by lazy { boxStore.boxFor() }
  private val chunkBox: Box<ChunkEntity> by lazy { boxStore.boxFor() }
  private val chunkVectorBox: Box<ChunkVectorEntity> by lazy { boxStore.boxFor() }
  private val insightBox: Box<InsightEntity> by lazy { boxStore.boxFor() }
  private val dossierBox: Box<DossierEntity> by lazy { boxStore.boxFor() }

  override fun readFingerprint(): IndexFingerprint? =
    fingerprintBox.all.firstOrNull()?.let { entity ->
      json.decodeFromString<IndexFingerprint>(entity.json)
    }

  override fun writeFingerprint(fingerprint: IndexFingerprint) {
    val serialized = json.encodeToString(fingerprint)
    boxStore.runInTx {
      fingerprintBox.removeAll()
      fingerprintBox.put(FingerprintEntity(json = serialized))
    }
  }

  override fun getAllDocuments(): List<IndexedDocument> =
    documentBox.all.map(::toIndexedDocument)

  override fun getAllDocumentMetadata(): List<DocumentMetadata> =
    documentBox.query().build().use { query ->
      query.property(DocumentEntity_.metadataJson).findStrings()
    }.map { json.decodeFromString<DocumentMetadata>(it) }

  override fun getDocument(id: DocumentId): IndexedDocument? =
    documentBox
      .query(DocumentEntity_.relativePath.equal(id.relativePath, QueryBuilder.StringOrder.CASE_SENSITIVE))
      .build()
      .use { query ->
        query.findUnique()?.let(::toIndexedDocument)
      }

  override fun upsertDocument(
    document: IndexedDocument,
    chunks: List<IndexedChunk>,
    deadlines: List<Insight.Deadline>?,
  ) {
    chunks.forEach { indexed ->
      val vec = indexed.vector
      require(vec == null || vec.size == HNSW_VECTOR_DIMENSIONS) {
        "Chunk vector must be null or have $HNSW_VECTOR_DIMENSIONS dimensions for HNSW index (got ${vec?.size})."
      }
    }
    val path = document.metadata.id.relativePath
    val metadataJson = json.encodeToString(document.metadata)
    val numbersJson = json.encodeToString(document.extractedNumbers.toList())
    boxStore.runInTx {
      val existingDoc = documentBox
        .query(DocumentEntity_.relativePath.equal(path, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.findUnique() }
      val docEntity = DocumentEntity(
        id = existingDoc?.id ?: 0L,
        relativePath = path,
        metadataJson = metadataJson,
        documentVector = document.documentVector?.copyOf(),
        extractedNumbersJson = numbersJson,
        lastModifiedEpochMillis = document.metadata.lastModifiedEpochMillis,
        isTrashed = document.metadata.isTrashed,
      )
      documentBox.put(docEntity)

      val existingVectors = chunkVectorBox
        .query(ChunkVectorEntity_.documentPath.equal(path, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      if (existingVectors.isNotEmpty()) {
        chunkVectorBox.remove(existingVectors)
      }
      val existingChunks = chunkBox
        .query(ChunkEntity_.documentPath.equal(path, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      if (existingChunks.isNotEmpty()) {
        chunkBox.remove(existingChunks)
      }
      if (chunks.isNotEmpty()) {
        val chunkEntities = chunks.map { indexed ->
          ChunkEntity(
            documentPath = path,
            pageNumber = indexed.chunk.pageNumber,
            chunkIndex = indexed.chunk.chunkIndex,
            text = indexed.chunk.text,
            searchText = indexed.chunk.text.lowercase(Locale.ROOT),
          )
        }
        chunkBox.put(chunkEntities)
        val vectorEntities = buildList {
          chunkEntities.forEachIndexed { index, entity ->
            val vec = chunks[index].vector ?: return@forEachIndexed
            add(
              ChunkVectorEntity(
                chunkId = entity.id,
                documentPath = path,
                vector = vec.copyOf(),
              ),
            )
          }
        }
        if (vectorEntities.isNotEmpty()) {
          chunkVectorBox.put(vectorEntities)
        }
      }
      if (deadlines != null) {
        replaceDocumentDeadlinesInTx(document.metadata.id, deadlines)
      }
    }
  }

  private fun replaceDocumentDeadlinesInTx(docId: DocumentId, deadlines: List<Insight.Deadline>) {
    val prefix = "deadline:${docId.relativePath}:"
    val prefixEntities = insightBox
      .query(InsightEntity_.insightId.startsWith(prefix, QueryBuilder.StringOrder.CASE_SENSITIVE))
      .build()
      .use { it.find() }
    val existingForDoc = mutableListOf<Pair<InsightEntity, Insight.Deadline>>()
    val existingByInsightId = HashMap<String, Pair<InsightEntity, Insight>>(prefixEntities.size)
    for (entity in prefixEntities) {
      val decoded = json.decodeFromString(Insight.serializer(), entity.json)
      existingByInsightId[entity.insightId] = entity to decoded
      if (decoded is Insight.Deadline && decoded.documentIds.firstOrNull() == docId) {
        existingForDoc.add(entity to decoded)
      }
    }
    if (deadlines.isEmpty() && existingForDoc.isEmpty()) return

    val nextById = deadlines.distinctBy { it.id }.associateBy { it.id }
    val extraIds = nextById.keys
      .map { it.value }
      .filter { it !in existingByInsightId && !it.startsWith(prefix) }
      .toTypedArray()
    if (extraIds.isNotEmpty()) {
      val extraEntities = insightBox
        .query(InsightEntity_.insightId.oneOf(extraIds, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      for (entity in extraEntities) {
        val decoded = json.decodeFromString(Insight.serializer(), entity.json)
        existingByInsightId[entity.insightId] = entity to decoded
      }
    }

    val toRemove = existingForDoc.filter { (_, d) -> d.id !in nextById }.map { (e, _) -> e }
    val toPut = mutableListOf<InsightEntity>()
    for ((id, fresh) in nextById) {
      val existingPair = existingByInsightId[id.value]
      val merged = if (existingPair != null) {
        fresh.copy(
          status = existingPair.second.status,
          notifiedAtEpochMillis = existingPair.second.notifiedAtEpochMillis,
        )
      } else {
        fresh
      }
      val encoded = json.encodeToString(Insight.serializer(), merged)
      if (existingPair == null || existingPair.first.json != encoded) {
        toPut.add(InsightEntity(id = existingPair?.first?.id ?: 0L, insightId = id.value, json = encoded))
      }
    }
    if (toRemove.isNotEmpty()) insightBox.remove(toRemove)
    if (toPut.isNotEmpty()) insightBox.put(toPut)
  }

  override fun updateDocumentSha256(id: DocumentId, sha256: String) {
    updateDocumentSha256Batch(mapOf(id to sha256))
  }

  override fun updateDocumentSha256Batch(updates: Map<DocumentId, String>) {
    if (updates.isEmpty()) return
    val shaByPath = updates.entries.associate { (id, sha) -> id.relativePath to sha }
    val paths = shaByPath.keys.toTypedArray()
    boxStore.runInTx {
      val entities = documentBox
        .query(DocumentEntity_.relativePath.oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      if (entities.isEmpty()) return@runInTx
      for (entity in entities) {
        val sha256 = shaByPath[entity.relativePath] ?: continue
        val decoded = json.decodeFromString<DocumentMetadata>(entity.metadataJson)
        entity.metadataJson = json.encodeToString(decoded.copy(sha256 = sha256))
        entity.lastModifiedEpochMillis = decoded.lastModifiedEpochMillis
        entity.isTrashed = decoded.isTrashed
      }
      documentBox.put(entities)
    }
  }

  override fun removeDocument(id: DocumentId) {
    removeDocuments(listOf(id))
  }

  override fun removeDocuments(ids: Collection<DocumentId>) {
    if (ids.isEmpty()) return
    val paths = ids.map { it.relativePath }.distinct().toTypedArray()
    boxStore.runInTx {
      val staleDocs = documentBox
        .query(DocumentEntity_.relativePath.oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      if (staleDocs.isNotEmpty()) documentBox.remove(staleDocs)
      val staleVectors = chunkVectorBox
        .query(ChunkVectorEntity_.documentPath.oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      if (staleVectors.isNotEmpty()) chunkVectorBox.remove(staleVectors)
      val staleChunks = chunkBox
        .query(ChunkEntity_.documentPath.oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      if (staleChunks.isNotEmpty()) chunkBox.remove(staleChunks)
    }
  }

  override fun nearestChunks(queryVector: FloatArray, maxResults: Int): List<Pair<ChunkText, Float>> {
    if (maxResults <= 0) return emptyList()
    if (queryVector.size != HNSW_VECTOR_DIMENSIONS) {
      logcat(LogPriority.WARN) {
        "nearestChunks dimension mismatch: expected=$HNSW_VECTOR_DIMENSIONS, actual=${queryVector.size}"
      }
      return emptyList()
    }
    return boxStore.callInReadTx {
      val scoredList = chunkVectorBox
        .query(ChunkVectorEntity_.vector.nearestNeighbors(queryVector, maxResults))
        .build()
        .use { query -> query.findWithScores() }
      if (scoredList.isEmpty()) return@callInReadTx emptyList()
      val chunkIds = scoredList.map { it.get().chunkId }.distinct().toLongArray()
      val chunksById = chunkBox.query(ChunkEntity_.id.oneOf(chunkIds))
        .build()
        .use { query -> query.find() }
        .associateBy { it.id }
      scoredList.mapNotNull { scored ->
        val chunkEntity = chunksById[scored.get().chunkId] ?: return@mapNotNull null
        // ObjectBox COSINE distance is in [0, 2]; convert to cosine similarity = 1 - distance.
        val similarity = (1.0 - scored.score).toFloat().coerceIn(-1f, 1f)
        ChunkText(
          documentId = DocumentId(chunkEntity.documentPath),
          pageNumber = chunkEntity.pageNumber,
          chunkIndex = chunkEntity.chunkIndex,
          text = chunkEntity.text,
        ) to similarity
      }
    }
  }

  override fun totalChunkCount(): Long = chunkBox.count()

  override fun findKeywordCandidateChunks(
    terms: List<String>,
    matchingDocIds: Set<DocumentId>,
    maxResults: Int,
    allowedDocIds: Set<DocumentId>?,
  ): List<ChunkText> {
    if (allowedDocIds != null && allowedDocIds.isEmpty()) return emptyList()
    val distinctTerms = terms.map { it.lowercase(Locale.ROOT) }.distinct().filter { it.isNotEmpty() }
    val scopedMatchingIds = if (allowedDocIds != null) matchingDocIds.intersect(allowedDocIds) else matchingDocIds
    if (maxResults <= 0 || (distinctTerms.isEmpty() && scopedMatchingIds.isEmpty())) return emptyList()
    val allowedPaths = allowedDocIds?.map { it.relativePath }?.toTypedArray()
    return boxStore.callInReadTx {
      val collected = LinkedHashMap<Long, ChunkText>(minOf(maxResults, 64))

      // Stage 1: exact multi-term AND matches so common single terms cannot crowd them out.
      if (distinctTerms.size >= 2) {
        val firstCondition: io.objectbox.query.QueryCondition<ChunkEntity> =
          ChunkEntity_.searchText.contains(distinctTerms.first(), QueryBuilder.StringOrder.CASE_SENSITIVE)
        val baseAndCondition = distinctTerms.drop(1).fold(firstCondition) { acc, term ->
          acc.and(ChunkEntity_.searchText.contains(term, QueryBuilder.StringOrder.CASE_SENSITIVE))
        }
        val andCondition = if (allowedPaths != null) {
          baseAndCondition.and(ChunkEntity_.documentPath.oneOf(allowedPaths, QueryBuilder.StringOrder.CASE_SENSITIVE))
        } else {
          baseAndCondition
        }
        collectChunks(andCondition, maxResults.toLong(), maxResults, collected)
      }

      // Stage 2: leading chunks from filename-matched docs (capped so one large PDF cannot dominate).
      if (scopedMatchingIds.isNotEmpty() && collected.size < maxResults) {
        val paths = scopedMatchingIds.map { it.relativePath }.toTypedArray()
        val filenameCap = minOf(maxResults - collected.size, maxOf(1, maxResults / 2))
        val filenameCondition = ChunkEntity_.documentPath
          .oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE)
          .and(ChunkEntity_.chunkIndex.less(LEADING_FILENAME_CHUNK_COUNT))
        collectChunks(filenameCondition, filenameCap.toLong(), maxResults, collected)
      }

      // Stage 3: backfill remaining budget rarest-term first using cheap count() checks.
      if (distinctTerms.isNotEmpty() && collected.size < maxResults) {
        val termCounts = distinctTerms.mapNotNull { term ->
          val baseCondition = ChunkEntity_.searchText.contains(term, QueryBuilder.StringOrder.CASE_SENSITIVE)
          val condition = if (allowedPaths != null) {
            baseCondition.and(ChunkEntity_.documentPath.oneOf(allowedPaths, QueryBuilder.StringOrder.CASE_SENSITIVE))
          } else {
            baseCondition
          }
          val count = chunkBox.query(condition).build().use { it.count() }
          if (count > 0L) Triple(term, condition, count) else null
        }.sortedBy { it.third }
        for ((_, condition, count) in termCounts) {
          if (collected.size >= maxResults) break
          collectChunks(condition, minOf(count, maxResults.toLong()), maxResults, collected)
        }
      }

      collected.values.toList()
    }
  }

  override fun getDocumentIdsWithChunks(ids: Set<DocumentId>): Set<DocumentId> {
    if (ids.isEmpty()) return emptySet()
    val paths = ids.map { it.relativePath }.toTypedArray()
    return chunkBox.query(ChunkEntity_.documentPath.oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE))
      .build()
      .use { query ->
        query.property(ChunkEntity_.documentPath)
          .distinct(QueryBuilder.StringOrder.CASE_SENSITIVE)
          .findStrings()
          .mapTo(HashSet()) { DocumentId(it) }
      }
  }

  private fun collectChunks(
    condition: io.objectbox.query.QueryCondition<ChunkEntity>,
    queryLimit: Long,
    maxCollected: Int,
    collected: LinkedHashMap<Long, ChunkText>,
  ) {
    if (queryLimit <= 0L || collected.size >= maxCollected) return
    val matches = chunkBox.query(condition).build().use { it.find(0L, queryLimit) }
    for (entity in matches) {
      if (collected.size >= maxCollected) break
      if (entity.id !in collected) {
        collected[entity.id] = ChunkText(
          documentId = DocumentId(entity.documentPath),
          pageNumber = entity.pageNumber,
          chunkIndex = entity.chunkIndex,
          text = entity.text,
        )
      }
    }
  }

  override fun getLeadingChunkTextsByDocument(maxChunksPerDoc: Int): Map<DocumentId, List<String>> {
    if (maxChunksPerDoc <= 0) return emptyMap()
    val byDoc = HashMap<DocumentId, MutableList<Pair<Int, String>>>()
    chunkBox.query(ChunkEntity_.chunkIndex.less(maxChunksPerDoc.toLong())).build().use { query ->
      for (entity in query.find()) {
        val docId = DocumentId(entity.documentPath)
        byDoc.getOrPut(docId) { mutableListOf() }.add(entity.chunkIndex to entity.text)
      }
    }
    return byDoc.mapValues { (_, entries) ->
      entries.sortedBy { it.first }.map { it.second }
    }
  }

  override fun getLeadingChunkTextsForDocuments(
    ids: Set<DocumentId>,
    maxChunksPerDoc: Int,
  ): Map<DocumentId, List<String>> {
    if (ids.isEmpty() || maxChunksPerDoc <= 0) return emptyMap()
    val paths = ids.map { it.relativePath }.toTypedArray()
    val byDoc = HashMap<DocumentId, MutableList<Pair<Int, String>>>()
    val condition = ChunkEntity_.documentPath
      .oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE)
      .and(ChunkEntity_.chunkIndex.less(maxChunksPerDoc.toLong()))
    chunkBox.query(condition).build().use { query ->
      for (entity in query.find()) {
        val docId = DocumentId(entity.documentPath)
        byDoc.getOrPut(docId) { mutableListOf() }.add(entity.chunkIndex to entity.text)
      }
    }
    return byDoc.mapValues { (_, entries) ->
      entries.sortedBy { it.first }.map { it.second }
    }
  }

  override fun observeIndexChanges(): Flow<Unit> = callbackFlow {
    val docSub = boxStore.subscribe(DocumentEntity::class.java).observer {
      trySend(Unit)
    }
    val dossierSub = boxStore.subscribe(DossierEntity::class.java).onlyChanges().observer {
      trySend(Unit)
    }
    awaitClose {
      docSub.cancel()
      dossierSub.cancel()
    }
  }
    .conflate()
    .flowOn(ioContext)

  private fun <E, T> observeEntity(
    entityClass: Class<E>,
    reader: () -> T,
  ): Flow<T> = callbackFlow {
    val subscription = boxStore.subscribe(entityClass).observer {
      trySend(Unit)
    }
    awaitClose { subscription.cancel() }
  }
    .conflate()
    .map { reader() }
    .distinctUntilChanged()
    .flowOn(ioContext)

  /**
   * Non-blocking observation of persisted insights backed directly by ObjectBox box change
   * notifications on [ioContext].
   */
  override fun observeInsights(): Flow<List<Insight>> =
    observeEntity(InsightEntity::class.java, ::readInsightsFromDb)

  override fun getAllInsights(): List<Insight> = readInsightsFromDb()

  override fun replaceInsights(insights: List<Insight>) {
    val deduped = insights.distinctBy { it.id }.sortedByDescending { it.createdAtEpochMillis }
    boxStore.runInTx {
      applyInsightDiff(deduped)
    }
  }

  override fun updateInsights(transform: (List<Insight>) -> List<Insight>): List<Insight> =
    boxStore.callInTx {
      val next = transform(readInsightsFromDb())
        .distinctBy { it.id }
        .sortedByDescending { it.createdAtEpochMillis }
      applyInsightDiff(next)
      next
    }

  override fun updateInsightStatus(id: InsightId, status: InsightStatus) {
    boxStore.runInTx {
      val existing = insightBox
        .query(InsightEntity_.insightId.equal(id.value, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.findUnique() }
        ?: return@runInTx
      val decoded = json.decodeFromString(Insight.serializer(), existing.json)
      if (decoded.status == status) return@runInTx
      val updatedInsight = withStatus(decoded, status)
      existing.json = json.encodeToString(Insight.serializer(), updatedInsight)
      insightBox.put(existing)
      if (decoded is Insight.Duplicate) {
        val next = recomputeStorageSavings(readInsightsFromDb())
        applyInsightDiff(next)
      }
    }
  }

  override fun markInsightsSeen(ids: Collection<InsightId>) {
    if (ids.isEmpty()) return
    val rawIds = ids.map { it.value }.distinct().toTypedArray()
    boxStore.runInTx {
      val entities = insightBox
        .query(InsightEntity_.insightId.oneOf(rawIds, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.find() }
      val toPut = mutableListOf<InsightEntity>()
      for (existing in entities) {
        val decoded = json.decodeFromString(Insight.serializer(), existing.json)
        if (decoded.status == InsightStatus.NEW) {
          existing.json = json.encodeToString(Insight.serializer(), withStatus(decoded, InsightStatus.SEEN))
          toPut.add(existing)
        }
      }
      if (toPut.isNotEmpty()) {
        insightBox.put(toPut)
      }
    }
  }

  override fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long) {
    boxStore.runInTx {
      val existing = insightBox
        .query(InsightEntity_.insightId.equal(id.value, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { it.findUnique() }
        ?: return@runInTx
      val decoded = json.decodeFromString(Insight.serializer(), existing.json)
      if (decoded.notifiedAtEpochMillis == notifiedAtEpochMillis) return@runInTx
      existing.json = json.encodeToString(Insight.serializer(), withNotifiedAt(decoded, notifiedAtEpochMillis))
      insightBox.put(existing)
    }
  }

  private fun applyInsightDiff(next: List<Insight>) {
    val existingEntities = insightBox.all
    val existingById = existingEntities.associateBy { it.insightId }
    val nextById = next.distinctBy { it.id }.associateBy { it.id.value }
    val toRemove = existingEntities.filter { it.insightId !in nextById }
    val toPut = mutableListOf<InsightEntity>()
    for ((insightId, insight) in nextById) {
      val encoded = json.encodeToString(Insight.serializer(), insight)
      val existing = existingById[insightId]
      if (existing == null || existing.json != encoded) {
        toPut.add(InsightEntity(id = existing?.id ?: 0L, insightId = insightId, json = encoded))
      }
    }
    if (toRemove.isNotEmpty()) insightBox.remove(toRemove)
    if (toPut.isNotEmpty()) insightBox.put(toPut)
  }

  override fun observeDossiers(): Flow<List<Dossier>> =
    observeEntity(DossierEntity::class.java, ::readDossiersFromDb)

  override fun getAllDossiers(): List<Dossier> = readDossiersFromDb()

  override fun replaceDossiers(dossiers: List<Dossier>) {
    val deduped = dossiers.distinctBy { it.id }
    boxStore.runInTx {
      applyDossierDiff(deduped)
    }
  }

  override fun updateDossiers(transform: (List<Dossier>) -> List<Dossier>): List<Dossier> =
    boxStore.callInTx {
      val next = transform(readDossiersFromDb()).distinctBy { it.id }
      applyDossierDiff(next)
      next
    }

  private fun applyDossierDiff(next: List<Dossier>) {
    val existingEntities = dossierBox.all
    val existingById = existingEntities.associateBy { it.dossierId }
    val nextById = next.distinctBy { it.id }.associateBy { it.id }
    val toRemove = existingEntities.filter { it.dossierId !in nextById }
    val toPut = mutableListOf<DossierEntity>()
    for ((dossierId, dossier) in nextById) {
      val encoded = json.encodeToString(dossier)
      val existing = existingById[dossierId]
      if (existing == null || existing.json != encoded) {
        toPut.add(DossierEntity(id = existing?.id ?: 0L, dossierId = dossierId, json = encoded))
      }
    }
    if (toRemove.isNotEmpty()) dossierBox.remove(toRemove)
    if (toPut.isNotEmpty()) dossierBox.put(toPut)
  }

  override fun getDocumentMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata> {
    if (ids.isEmpty()) return emptyMap()
    val paths = ids.map { it.relativePath }.toTypedArray()
    return boxStore.callInReadTx {
      val metadataJsons = documentBox
        .query(DocumentEntity_.relativePath.oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE))
        .build()
        .use { query ->
          query.property(DocumentEntity_.metadataJson).findStrings()
        }
      metadataJsons.asSequence()
        .map { json.decodeFromString<DocumentMetadata>(it) }
        .associateBy { it.id }
    }
  }

  override fun getIndexStats(): IndexStats = boxStore.callInReadTx {
    val metadataJsons = documentBox.query().build().use { query ->
      query.property(DocumentEntity_.metadataJson).findStrings()
    }
    var indexed = 0
    var metadataOnly = 0
    var pendingCamera = 0
    var pendingOcr = 0
    var failed = 0
    for (raw in metadataJsons) {
      val metadata = json.decodeFromString<DocumentMetadata>(raw)
      when (metadata.extractionStatus) {
        ExtractionStatus.INDEXED -> indexed++
        ExtractionStatus.METADATA_ONLY -> metadataOnly++
        ExtractionStatus.PENDING -> {
          if (DefaultDocumentIndexer.isDeferredCameraImage(metadata)) {
            pendingCamera++
          } else {
            pendingOcr++
          }
        }
        ExtractionStatus.FAILED -> failed++
      }
    }
    val insightJsons = insightBox.query().build().use { query ->
      query.property(InsightEntity_.json).findStrings()
    }
    val activeInsights = insightJsons.count { raw ->
      val insight = json.decodeFromString(Insight.serializer(), raw)
      insight.status != InsightStatus.DISMISSED && insight.status != InsightStatus.DONE
    }
    IndexStats(
      totalDocumentCount = metadataJsons.size,
      indexedDocumentCount = indexed,
      metadataOnlyCount = metadataOnly,
      pendingCameraCount = pendingCamera,
      pendingOcrModelCount = pendingOcr,
      failedDocumentCount = failed,
      totalChunkCount = chunkBox.count(),
      dossierCount = dossierBox.count().toInt(),
      activeInsightCount = activeInsights,
      indexSizeBytes = boxStore.dbSizeOnDisk.coerceAtLeast(0L),
      embedderSignature = readFingerprint()?.embedderSignature,
    )
  }

  override fun clearIndexForReindex() {
    boxStore.runInTx {
      fingerprintBox.removeAll()
      documentBox.removeAll()
      chunkVectorBox.removeAll()
      chunkBox.removeAll()
    }
  }

  override fun clearAll() {
    boxStore.runInTx {
      fingerprintBox.removeAll()
      documentBox.removeAll()
      chunkVectorBox.removeAll()
      chunkBox.removeAll()
      insightBox.removeAll()
      dossierBox.removeAll()
    }
  }

  override fun close() {
    if (lazyBoxStore.isInitialized()) {
      logcat(LogPriority.INFO) { "Closing ObjectBoxIndexStore" }
      lazyBoxStore.value.close()
    }
  }

  private fun readInsightsFromDb(): List<Insight> =
    insightBox.all
      .map { json.decodeFromString(Insight.serializer(), it.json) }
      .sortedByDescending { it.createdAtEpochMillis }

  private fun readDossiersFromDb(): List<Dossier> =
    dossierBox.all.map { json.decodeFromString<Dossier>(it.json) }

  private fun toIndexedDocument(entity: DocumentEntity): IndexedDocument =
    IndexedDocument(
      metadata = json.decodeFromString<DocumentMetadata>(entity.metadataJson),
      documentVector = entity.documentVector?.copyOf(),
      extractedNumbers = json.decodeFromString<List<String>>(entity.extractedNumbersJson).toSet(),
    )

  private fun withStatus(insight: Insight, status: InsightStatus): Insight = when (insight) {
    is Insight.Deadline -> insight.copy(status = status)
    is Insight.Duplicate -> insight.copy(status = status)
    is Insight.StorageSavings -> insight.copy(status = status)
  }

  private fun withNotifiedAt(insight: Insight, epochMillis: Long): Insight = when (insight) {
    is Insight.Deadline -> insight.copy(notifiedAtEpochMillis = epochMillis)
    is Insight.Duplicate -> insight.copy(notifiedAtEpochMillis = epochMillis)
    is Insight.StorageSavings -> insight.copy(notifiedAtEpochMillis = epochMillis)
  }

  private fun recomputeStorageSavings(insights: List<Insight>): List<Insight> {
    val existingSavings = insights.firstOrNull {
      it.id == STORAGE_SAVINGS_INSIGHT_ID && it is Insight.StorageSavings
    } as? Insight.StorageSavings
    val allDuplicates = insights.filterIsInstance<Insight.Duplicate>()
    val activeDuplicates = allDuplicates.filter {
      it.status != InsightStatus.DISMISSED && it.status != InsightStatus.DONE
    }
    val totalReclaimable = activeDuplicates.sumOf { it.group.reclaimableBytes }
    val staleFileCount = existingSavings?.staleFileCount ?: 0
    if (totalReclaimable == 0L && staleFileCount == 0) {
      return if (existingSavings == null) {
        insights
      } else {
        insights.filterNot { it.id == STORAGE_SAVINGS_INSIGHT_ID }
      }
    }
    val activeDupMemberIds = activeDuplicates.flatMap { dup ->
      dup.group.members.map { it.id }
    }
    if (existingSavings == null) {
      val synthesized = Insight.StorageSavings(
        id = STORAGE_SAVINGS_INSIGHT_ID,
        status = InsightStatus.NEW,
        documentIds = activeDupMemberIds.distinct(),
        createdAtEpochMillis = activeDuplicates.maxOf { it.createdAtEpochMillis },
        reclaimableBytes = totalReclaimable,
        duplicateGroupCount = activeDuplicates.size,
        staleFileCount = 0,
      )
      return insights + synthesized
    }
    val allDupMemberIds = allDuplicates.flatMapTo(mutableSetOf()) { dup ->
      dup.group.members.map { it.id }
    }
    val retainedStaleDocIds = if (staleFileCount > 0) {
      existingSavings.documentIds.filter { it !in allDupMemberIds }
    } else {
      emptyList()
    }
    val updatedSavings = existingSavings.copy(
      documentIds = (activeDupMemberIds + retainedStaleDocIds).distinct(),
      reclaimableBytes = totalReclaimable,
      duplicateGroupCount = activeDuplicates.size,
    )
    return insights.map { insight ->
      if (insight.id == STORAGE_SAVINGS_INSIGHT_ID) updatedSavings else insight
    }
  }

  private companion object {
    const val STORE_NAME = "semantic_index_objectbox"
    const val HNSW_VECTOR_DIMENSIONS = 256
    const val LEADING_FILENAME_CHUNK_COUNT = 2L
    val STORAGE_SAVINGS_INSIGHT_ID = InsightId("savings:global")
  }
}
