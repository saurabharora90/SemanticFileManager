package dev.bongballe.data.index

import android.content.Context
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
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Metro `@SingleIn(AppScope::class)` holder for the module-internal [ObjectBoxIndexStore], keeping
 * [IndexStore] and ObjectBox entities `internal` while sharing one store instance per `AppGraph`.
 */
@SingleIn(AppScope::class)
@Inject
class IndexStoreHolder(context: Context) : Closeable {
  internal val store: IndexStore = ObjectBoxIndexStore(context)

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
internal class ObjectBoxIndexStore private constructor(private val boxStore: BoxStore) :
  IndexStore,
  Closeable {

  constructor(context: Context) : this(
    MyObjectBox.builder()
      .androidContext(context.applicationContext)
      .name(STORE_NAME)
      .build(),
  )

  internal constructor(baseDirectory: File) : this(
    MyObjectBox.builder()
      .baseDirectory(baseDirectory)
      .build(),
  )

  private val json = Json { ignoreUnknownKeys = true }
  private val fingerprintBox: Box<FingerprintEntity> = boxStore.boxFor()
  private val documentBox: Box<DocumentEntity> = boxStore.boxFor()
  private val chunkBox: Box<ChunkEntity> = boxStore.boxFor()
  private val insightBox: Box<InsightEntity> = boxStore.boxFor()
  private val dossierBox: Box<DossierEntity> = boxStore.boxFor()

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
    val path = document.metadata.id.relativePath
    val metadataJson = json.encodeToString(document.metadata)
    val numbersJson = json.encodeToString(document.extractedNumbers.toList())
    boxStore.runInTx {
      val existingDoc = documentBox.query(DocumentEntity_.relativePath.equal(path)).build().use { it.findUnique() }
      val docEntity = DocumentEntity(
        id = existingDoc?.id ?: 0L,
        relativePath = path,
        scanRoot = document.metadata.scanRoot.name,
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
              vector = indexed.vector.copyOf(),
            )
          },
        )
      }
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
    if (maxResults <= 0 || queryVector.isEmpty()) return emptyList()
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

  override fun getChunksForDocument(id: DocumentId): List<IndexedChunk> =
    chunkBox.query(ChunkEntity_.documentPath.equal(id.relativePath)).build().use { query ->
      query.find().mapNotNull { entity ->
        val vec = entity.vector ?: return@mapNotNull null
        toIndexedChunk(entity, vec)
      }.sortedBy { it.chunk.chunkIndex }
    }

  /**
   * Non-blocking observation of persisted insights; avoids synchronous disk I/O on the caller's
   * thread (such as Main) by emitting the in-memory [MutableStateFlow] hydrated on background
   * mutations/reads.
   */
  override fun observeInsights(): Flow<List<Insight>> = insightsFlow.asStateFlow()

  override fun getAllInsights(): List<Insight> {
    val list = readInsightsFromDb()
    insightsFlow.value = list
    flowsHydrated = true
    return list
  }

  override fun replaceInsights(insights: List<Insight>) {
    val entities = insights.map { insight ->
      InsightEntity(
        insightId = insight.id.value,
        json = json.encodeToString(Insight.serializer(), insight),
      )
    }
    boxStore.runInTx {
      insightBox.removeAll()
      if (entities.isNotEmpty()) {
        insightBox.put(entities)
      }
    }
    insightsFlow.value = insights.sortedByDescending { it.createdAtEpochMillis }
    flowsHydrated = true
  }

  override fun updateInsightStatus(id: InsightId, status: InsightStatus) {
    val updated = boxStore.callInTx {
      val current = readInsightsFromDb().map { insight ->
        if (insight.id == id) withStatus(insight, status) else insight
      }
      insightBox.removeAll()
      insightBox.put(
        current.map { insight ->
          InsightEntity(
            insightId = insight.id.value,
            json = json.encodeToString(Insight.serializer(), insight),
          )
        },
      )
      current
    }
    insightsFlow.value = updated
    flowsHydrated = true
  }

  override fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long) {
    val updated = boxStore.callInTx {
      val current = readInsightsFromDb().map { insight ->
        if (insight.id == id) withNotifiedAt(insight, notifiedAtEpochMillis) else insight
      }
      insightBox.removeAll()
      insightBox.put(
        current.map { insight ->
          InsightEntity(
            insightId = insight.id.value,
            json = json.encodeToString(Insight.serializer(), insight),
          )
        },
      )
      current
    }
    insightsFlow.value = updated
    flowsHydrated = true
  }

  override fun observeDossiers(): Flow<List<Dossier>> = dossiersFlow.asStateFlow()

  override fun getAllDossiers(): List<Dossier> {
    val list = readDossiersFromDb()
    dossiersFlow.value = list
    flowsHydrated = true
    return list
  }

  override fun replaceDossiers(dossiers: List<Dossier>) {
    boxStore.runInTx {
      dossierBox.removeAll()
      if (dossiers.isNotEmpty()) {
        dossierBox.put(
          dossiers.map { dossier ->
            DossierEntity(
              dossierId = dossier.id,
              json = json.encodeToString(dossier),
            )
          },
        )
      }
    }
    dossiersFlow.value = dossiers
    flowsHydrated = true
  }

  override fun updateDossiers(transform: (List<Dossier>) -> List<Dossier>): List<Dossier> {
    val updated = boxStore.callInTx {
      val next = transform(readDossiersFromDb())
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
    flowsHydrated = true
    return updated
  }

  override fun clearAll() {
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

  override fun close() {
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

  private fun toIndexedChunk(entity: ChunkEntity, vector: FloatArray): IndexedChunk =
    IndexedChunk(
      chunk = DocumentChunk(
        documentId = DocumentId(entity.documentPath),
        pageNumber = entity.pageNumber,
        chunkIndex = entity.chunkIndex,
        text = entity.text,
      ),
      vector = vector.copyOf(),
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
  }
}
