package dev.bongballe.data.index

import android.content.Context
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexFingerprint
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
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
  private val boxStore: BoxStore,
  private val ioContext: CoroutineContext,
) : IndexStore,
  Closeable {

  constructor(
    context: Context,
    ioContext: CoroutineContext = Dispatchers.IO,
  ) : this(
    boxStore = MyObjectBox.builder()
      .androidContext(context.applicationContext)
      .name(STORE_NAME)
      .build(),
    ioContext = ioContext,
  )

  internal constructor(
    baseDirectory: File,
    ioContext: CoroutineContext = Dispatchers.IO,
  ) : this(
    boxStore = MyObjectBox.builder()
      .baseDirectory(baseDirectory)
      .build(),
    ioContext = ioContext,
  )

  init {
    logcat(LogPriority.INFO) { "Opened ObjectBoxIndexStore" }
  }

  private val json = Json { ignoreUnknownKeys = true }
  private val fingerprintBox: Box<FingerprintEntity> = boxStore.boxFor()
  private val documentBox: Box<DocumentEntity> = boxStore.boxFor()
  private val chunkBox: Box<ChunkEntity> = boxStore.boxFor()
  private val insightBox: Box<InsightEntity> = boxStore.boxFor()
  private val dossierBox: Box<DossierEntity> = boxStore.boxFor()

  private val stateLock = Any()
  private val insightsFlow = MutableStateFlow<List<Insight>>(emptyList())
  private val dossiersFlow = MutableStateFlow<List<Dossier>>(emptyList())

  @Volatile
  private var flowsHydrated = false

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

  override fun getDocument(id: DocumentId): IndexedDocument? =
    documentBox.query(DocumentEntity_.relativePath.equal(id.relativePath)).build().use { query ->
      query.findUnique()?.let(::toIndexedDocument)
    }

  override fun upsertDocument(document: IndexedDocument, chunks: List<IndexedChunk>) {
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
      val existingDoc = documentBox.query(DocumentEntity_.relativePath.equal(path)).build().use { it.findUnique() }
      val docEntity = DocumentEntity(
        id = existingDoc?.id ?: 0L,
        relativePath = path,
        metadataJson = metadataJson,
        documentVector = document.documentVector?.copyOf(),
        extractedNumbersJson = numbersJson,
      )
      documentBox.put(docEntity)

      val existingChunks = chunkBox.query(ChunkEntity_.documentPath.equal(path)).build().use { it.find() }
      if (existingChunks.isNotEmpty()) {
        chunkBox.remove(existingChunks)
      }
      if (chunks.isNotEmpty()) {
        chunkBox.put(
          chunks.map { indexed ->
            ChunkEntity(
              documentPath = path,
              pageNumber = indexed.chunk.pageNumber,
              chunkIndex = indexed.chunk.chunkIndex,
              text = indexed.chunk.text,
              searchText = indexed.chunk.text.lowercase(Locale.ROOT),
              vector = indexed.vector?.copyOf(),
            )
          },
        )
      }
    }
  }

  override fun updateDocumentSha256(id: DocumentId, sha256: String) {
    val path = id.relativePath
    boxStore.runInTx {
      val existing = documentBox.query(DocumentEntity_.relativePath.equal(path)).build().use { it.findUnique() }
        ?: return@runInTx
      val decoded = json.decodeFromString<DocumentMetadata>(existing.metadataJson)
      existing.metadataJson = json.encodeToString(decoded.copy(sha256 = sha256))
      documentBox.put(existing)
    }
  }

  override fun removeDocument(id: DocumentId) {
    val path = id.relativePath
    boxStore.runInTx {
      documentBox.query(DocumentEntity_.relativePath.equal(path)).build().use { query ->
        query.findUnique()?.let { documentBox.remove(it) }
      }
      chunkBox.query(ChunkEntity_.documentPath.equal(path)).build().use { query ->
        val stale = query.find()
        if (stale.isNotEmpty()) chunkBox.remove(stale)
      }
    }
  }

  override fun nearestChunks(queryVector: FloatArray, maxResults: Int): List<Pair<IndexedChunk, Float>> {
    if (maxResults <= 0) return emptyList()
    if (queryVector.size != HNSW_VECTOR_DIMENSIONS) {
      logcat(LogPriority.WARN) {
        "nearestChunks dimension mismatch: expected=$HNSW_VECTOR_DIMENSIONS, actual=${queryVector.size}"
      }
      return emptyList()
    }
    return chunkBox.query(ChunkEntity_.vector.nearestNeighbors(queryVector, maxResults)).build().use { query ->
      query.findWithScores().mapNotNull { scored ->
        val entity = scored.get()
        val vec = entity.vector ?: return@mapNotNull null
        // ObjectBox COSINE distance is in [0, 2]; convert to cosine similarity = 1 - distance.
        val similarity = (1.0 - scored.score).toFloat().coerceIn(-1f, 1f)
        toIndexedChunk(entity, vec) to similarity
      }
    }
  }

  override fun getAllChunks(): List<IndexedChunk> =
    chunkBox.all.map { entity -> toIndexedChunk(entity, entity.vector) }

  override fun getChunksForDocument(id: DocumentId): List<IndexedChunk> =
    chunkBox.query(ChunkEntity_.documentPath.equal(id.relativePath)).build().use { query ->
      query.find()
        .map { entity -> toIndexedChunk(entity, entity.vector) }
        .sortedBy { it.chunk.chunkIndex }
    }

  override fun totalChunkCount(): Long = chunkBox.count()

  override fun findKeywordCandidateChunks(
    terms: List<String>,
    matchingDocIds: Set<DocumentId>,
    maxResults: Int,
  ): List<ChunkText> {
    val distinctTerms = terms.map { it.lowercase(Locale.ROOT) }.distinct().filter { it.isNotEmpty() }
    if (maxResults <= 0 || (distinctTerms.isEmpty() && matchingDocIds.isEmpty())) return emptyList()
    val collected = LinkedHashMap<Long, ChunkText>(minOf(maxResults, 64))

    // Stage 1: exact multi-term AND matches so common single terms cannot crowd them out.
    if (distinctTerms.size >= 2) {
      val firstCondition: io.objectbox.query.QueryCondition<ChunkEntity> =
        ChunkEntity_.searchText.contains(distinctTerms.first(), QueryBuilder.StringOrder.CASE_SENSITIVE)
      val andCondition = distinctTerms.drop(1).fold(firstCondition) { acc, term ->
        acc.and(ChunkEntity_.searchText.contains(term, QueryBuilder.StringOrder.CASE_SENSITIVE))
      }
      collectChunks(andCondition, maxResults.toLong(), maxResults, collected)
    }

    // Stage 2: leading chunks from filename-matched docs (capped so one large PDF cannot dominate).
    if (matchingDocIds.isNotEmpty() && collected.size < maxResults) {
      val paths = matchingDocIds.map { it.relativePath }.toTypedArray()
      val filenameCap = minOf(maxResults - collected.size, maxOf(1, maxResults / 2))
      val filenameCondition = ChunkEntity_.documentPath
        .oneOf(paths, QueryBuilder.StringOrder.CASE_SENSITIVE)
        .and(ChunkEntity_.chunkIndex.less(LEADING_FILENAME_CHUNK_COUNT))
      collectChunks(filenameCondition, filenameCap.toLong(), maxResults, collected)
    }

    // Stage 3: backfill remaining budget rarest-term first using cheap count() checks.
    if (distinctTerms.isNotEmpty() && collected.size < maxResults) {
      val termCounts = distinctTerms.mapNotNull { term ->
        val condition = ChunkEntity_.searchText.contains(term, QueryBuilder.StringOrder.CASE_SENSITIVE)
        val count = chunkBox.query(condition).build().use { it.count() }
        if (count > 0L) Triple(term, condition, count) else null
      }.sortedBy { it.third }
      for ((_, condition, count) in termCounts) {
        if (collected.size >= maxResults) break
        collectChunks(condition, minOf(count, maxResults.toLong()), maxResults, collected)
      }
    }

    return collected.values.toList()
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

  /**
   * Non-blocking observation of persisted insights; hydrates asynchronously on [ioContext] on cold
   * launch before streaming live updates from [insightsFlow].
   */
  override fun observeInsights(): Flow<List<Insight>> = flow {
    if (!flowsHydrated) {
      withContext(ioContext) { hydrateFlowsIfNeeded() }
    }
    emitAll(insightsFlow)
  }

  override fun getAllInsights(): List<Insight> = synchronized(stateLock) {
    val list = readInsightsFromDb()
    insightsFlow.value = list
    list
  }

  override fun replaceInsights(insights: List<Insight>) {
    val deduped = insights.distinctBy { it.id }.sortedByDescending { it.createdAtEpochMillis }
    val entities = deduped.map { insight ->
      InsightEntity(
        insightId = insight.id.value,
        json = json.encodeToString(Insight.serializer(), insight),
      )
    }
    synchronized(stateLock) {
      boxStore.runInTx {
        insightBox.removeAll()
        if (entities.isNotEmpty()) {
          insightBox.put(entities)
        }
      }
      insightsFlow.value = deduped
      if (!flowsHydrated) {
        dossiersFlow.value = readDossiersFromDb()
        flowsHydrated = true
      }
    }
  }

  override fun updateInsightStatus(id: InsightId, status: InsightStatus) {
    synchronized(stateLock) {
      val updated = boxStore.callInTx {
        val current = readInsightsFromDb().map { insight ->
          if (insight.id == id) withStatus(insight, status) else insight
        }
        insightBox.removeAll()
        if (current.isNotEmpty()) {
          insightBox.put(
            current.map { insight ->
              InsightEntity(
                insightId = insight.id.value,
                json = json.encodeToString(Insight.serializer(), insight),
              )
            },
          )
        }
        current
      }
      insightsFlow.value = updated
      if (!flowsHydrated) {
        dossiersFlow.value = readDossiersFromDb()
        flowsHydrated = true
      }
    }
  }

  override fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long) {
    synchronized(stateLock) {
      val updated = boxStore.callInTx {
        val current = readInsightsFromDb().map { insight ->
          if (insight.id == id) withNotifiedAt(insight, notifiedAtEpochMillis) else insight
        }
        insightBox.removeAll()
        if (current.isNotEmpty()) {
          insightBox.put(
            current.map { insight ->
              InsightEntity(
                insightId = insight.id.value,
                json = json.encodeToString(Insight.serializer(), insight),
              )
            },
          )
        }
        current
      }
      insightsFlow.value = updated
      if (!flowsHydrated) {
        dossiersFlow.value = readDossiersFromDb()
        flowsHydrated = true
      }
    }
  }

  override fun observeDossiers(): Flow<List<Dossier>> = flow {
    if (!flowsHydrated) {
      withContext(ioContext) { hydrateFlowsIfNeeded() }
    }
    emitAll(dossiersFlow)
  }

  override fun getAllDossiers(): List<Dossier> = synchronized(stateLock) {
    val list = readDossiersFromDb()
    dossiersFlow.value = list
    list
  }

  override fun replaceDossiers(dossiers: List<Dossier>) {
    val deduped = dossiers.distinctBy { it.id }
    synchronized(stateLock) {
      boxStore.runInTx {
        dossierBox.removeAll()
        if (deduped.isNotEmpty()) {
          dossierBox.put(
            deduped.map { dossier ->
              DossierEntity(
                dossierId = dossier.id,
                json = json.encodeToString(dossier),
              )
            },
          )
        }
      }
      dossiersFlow.value = deduped
      if (!flowsHydrated) {
        insightsFlow.value = readInsightsFromDb()
        flowsHydrated = true
      }
    }
  }

  override fun updateDossiers(transform: (List<Dossier>) -> List<Dossier>): List<Dossier> =
    synchronized(stateLock) {
      val updated = boxStore.callInTx {
        val next = transform(readDossiersFromDb()).distinctBy { it.id }
        dossierBox.removeAll()
        if (next.isNotEmpty()) {
          dossierBox.put(
            next.map { dossier ->
              DossierEntity(
                dossierId = dossier.id,
                json = json.encodeToString(dossier),
              )
            },
          )
        }
        next
      }
      dossiersFlow.value = updated
      if (!flowsHydrated) {
        insightsFlow.value = readInsightsFromDb()
        flowsHydrated = true
      }
      updated
    }

  override fun clearIndexForReindex() {
    boxStore.runInTx {
      fingerprintBox.removeAll()
      documentBox.removeAll()
      chunkBox.removeAll()
    }
  }

  override fun clearAll() {
    synchronized(stateLock) {
      boxStore.runInTx {
        fingerprintBox.removeAll()
        documentBox.removeAll()
        chunkBox.removeAll()
        insightBox.removeAll()
        dossierBox.removeAll()
      }
      insightsFlow.value = emptyList()
      dossiersFlow.value = emptyList()
      flowsHydrated = true
    }
  }

  private fun hydrateFlowsIfNeeded() {
    if (flowsHydrated) return
    synchronized(stateLock) {
      if (flowsHydrated) return
      val insights = readInsightsFromDb()
      val dossiers = readDossiersFromDb()
      insightsFlow.value = insights
      dossiersFlow.value = dossiers
      flowsHydrated = true
      logcat(LogPriority.DEBUG) {
        "Hydrated ObjectBoxIndexStore flows: insights=${insights.size}, dossiers=${dossiers.size}"
      }
    }
  }

  override fun close() {
    logcat(LogPriority.INFO) { "Closing ObjectBoxIndexStore" }
    boxStore.close()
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

  private fun toIndexedChunk(entity: ChunkEntity, vector: FloatArray?): IndexedChunk =
    IndexedChunk(
      chunk = DocumentChunk(
        documentId = DocumentId(entity.documentPath),
        pageNumber = entity.pageNumber,
        chunkIndex = entity.chunkIndex,
        text = entity.text,
      ),
      vector = vector?.copyOf(),
    )

  private fun withStatus(insight: Insight, status: InsightStatus): Insight = when (insight) {
    is Insight.Deadline -> insight.copy(status = status)
    is Insight.Duplicate -> insight.copy(status = status)
    is Insight.StorageSavings -> insight.copy(status = status)
    is Insight.VersionDiff -> insight.copy(status = status)
    is Insight.Bill -> insight.copy(status = status)
  }

  private fun withNotifiedAt(insight: Insight, epochMillis: Long): Insight = when (insight) {
    is Insight.Deadline -> insight.copy(notifiedAtEpochMillis = epochMillis)
    is Insight.Duplicate -> insight.copy(notifiedAtEpochMillis = epochMillis)
    is Insight.StorageSavings -> insight.copy(notifiedAtEpochMillis = epochMillis)
    is Insight.VersionDiff -> insight.copy(notifiedAtEpochMillis = epochMillis)
    is Insight.Bill -> insight.copy(notifiedAtEpochMillis = epochMillis)
  }

  private companion object {
    const val STORE_NAME = "semantic_index_objectbox"
    const val HNSW_VECTOR_DIMENSIONS = 256
    const val LEADING_FILENAME_CHUNK_COUNT = 2L
  }
}
