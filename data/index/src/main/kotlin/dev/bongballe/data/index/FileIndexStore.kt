package dev.bongballe.data.index

import android.content.Context
import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.ScanRoot
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

interface IndexDirectoryProvider {
  val indexDirectory: File
}

@ContributesBinding(AppScope::class)
@Inject
internal class AndroidIndexDirectoryProvider(private val context: Context) : IndexDirectoryProvider {
  override val indexDirectory: File
    get() = File(context.noBackupFilesDir, "semantic_index")
}

/**
 * Atomic file-backed persistent [IndexStore] that keeps an in-memory mirror for sub-10ms queries
 * and writes durably via temp-file + rename on mutations.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
internal class FileIndexStore(private val directoryProvider: IndexDirectoryProvider) : IndexStore {

  private val lock = Any()
  private var loaded = false
  private var fingerprint: IndexFingerprint? = null
  private val documents = LinkedHashMap<DocumentId, IndexedDocument>()
  private val chunksByDoc = LinkedHashMap<DocumentId, List<IndexedChunk>>()
  private val insights = LinkedHashMap<InsightId, Insight>()
  private val dossiers = LinkedHashMap<String, Dossier>()

  private val insightsFlow = MutableStateFlow<List<Insight>>(emptyList())
  private val dossiersFlow = MutableStateFlow<List<Dossier>>(emptyList())

  override fun readFingerprint(): IndexFingerprint? = synchronized(lock) {
    ensureLoaded()
    fingerprint
  }

  override fun writeFingerprint(fingerprint: IndexFingerprint) = synchronized(lock) {
    ensureLoaded()
    this.fingerprint = fingerprint
    persistLocked()
  }

  override fun getAllDocuments(): List<IndexedDocument> = synchronized(lock) {
    ensureLoaded()
    documents.values.toList()
  }

  override fun getDocument(id: DocumentId): IndexedDocument? = synchronized(lock) {
    ensureLoaded()
    documents[id]
  }

  override fun upsertDocument(document: IndexedDocument, chunks: List<IndexedChunk>) = synchronized(lock) {
    ensureLoaded()
    documents[document.metadata.id] = document
    chunksByDoc[document.metadata.id] = chunks
    persistLocked()
  }

  override fun removeDocument(id: DocumentId) = synchronized(lock) {
    ensureLoaded()
    val removedDoc = documents.remove(id)
    val removedChunks = chunksByDoc.remove(id)
    if (removedDoc != null || removedChunks != null) {
      persistLocked()
    }
  }

  override fun getAllChunks(): List<IndexedChunk> = synchronized(lock) {
    ensureLoaded()
    chunksByDoc.values.flatten()
  }

  override fun getChunksForDocument(id: DocumentId): List<IndexedChunk> = synchronized(lock) {
    ensureLoaded()
    chunksByDoc[id].orEmpty()
  }

  override fun observeInsights(): Flow<List<Insight>> {
    synchronized(lock) { ensureLoaded() }
    return insightsFlow.asStateFlow()
  }

  override fun getAllInsights(): List<Insight> = synchronized(lock) {
    ensureLoaded()
    insights.values.toList()
  }

  override fun upsertInsights(insights: List<Insight>) = synchronized(lock) {
    ensureLoaded()
    for (incoming in insights) {
      val existing = this.insights[incoming.id]
      val merged = if (existing != null) {
        preserveStatusAndNotification(incoming, existing.status, existing.notifiedAtEpochMillis)
      } else {
        incoming
      }
      this.insights[merged.id] = merged
    }
    publishFlowsLocked()
    persistLocked()
  }

  override fun updateInsightStatus(id: InsightId, status: InsightStatus) = synchronized(lock) {
    ensureLoaded()
    val existing = insights[id] ?: return@synchronized
    insights[id] = preserveStatusAndNotification(existing, status, existing.notifiedAtEpochMillis)
    publishFlowsLocked()
    persistLocked()
  }

  override fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long) = synchronized(lock) {
    ensureLoaded()
    val existing = insights[id] ?: return@synchronized
    insights[id] = preserveStatusAndNotification(existing, existing.status, notifiedAtEpochMillis)
    publishFlowsLocked()
    persistLocked()
  }

  override fun observeDossiers(): Flow<List<Dossier>> {
    synchronized(lock) { ensureLoaded() }
    return dossiersFlow.asStateFlow()
  }

  override fun getAllDossiers(): List<Dossier> = synchronized(lock) {
    ensureLoaded()
    dossiers.values.toList()
  }

  override fun replaceDossiers(dossiers: List<Dossier>) = synchronized(lock) {
    ensureLoaded()
    this.dossiers.clear()
    for (dossier in dossiers) {
      this.dossiers[dossier.id] = dossier
    }
    publishFlowsLocked()
    persistLocked()
  }

  override fun clearAll() {
    synchronized(lock) {
      loaded = true
      fingerprint = null
      documents.clear()
      chunksByDoc.clear()
      insights.clear()
      dossiers.clear()
      publishFlowsLocked()
      storeFile().delete()
    }
  }

  private fun preserveStatusAndNotification(
    insight: Insight,
    status: InsightStatus,
    notifiedAt: Long?,
  ): Insight =
    when (insight) {
      is Insight.Deadline -> insight.copy(status = status, notifiedAtEpochMillis = notifiedAt)
      is Insight.Duplicate -> insight.copy(status = status, notifiedAtEpochMillis = notifiedAt)
      is Insight.StorageSavings -> insight.copy(status = status, notifiedAtEpochMillis = notifiedAt)
      is Insight.VersionDiff -> insight.copy(status = status, notifiedAtEpochMillis = notifiedAt)
      is Insight.Bill -> insight.copy(status = status, notifiedAtEpochMillis = notifiedAt)
    }

  private fun publishFlowsLocked() {
    insightsFlow.value = insights.values.sortedByDescending { it.createdAtEpochMillis }
    dossiersFlow.value = dossiers.values.sortedWith(
      compareByDescending<Dossier> { it.isPinned }.thenBy { it.name.lowercase() },
    )
  }

  private fun storeFile(): File = File(directoryProvider.indexDirectory, STORE_FILE_NAME)

  private fun ensureLoaded() {
    if (loaded) return
    loaded = true
    val file = storeFile()
    if (!file.isFile) return
    try {
      DataInputStream(file.inputStream().buffered()).use { input ->
        val magic = input.readInt()
        val version = input.readInt()
        if (magic != STORE_MAGIC || version != STORE_FORMAT_VERSION) return

        fingerprint = if (input.readBoolean()) {
          IndexFingerprint(
            indexVersion = input.readInt(),
            embedderSignature = input.readUTF(),
            embeddingDimension = input.readInt(),
            mediaStoreVersion = input.readNullableUtf(),
            lastMediaStoreGeneration = input.readLong(),
          )
        } else {
          null
        }

        val docCount = input.readInt()
        repeat(docCount) {
          val meta = input.readMetadata()
          val vec = input.readNullableFloatArray()
          val numCount = input.readInt()
          val nums = LinkedHashSet<String>(numCount)
          repeat(numCount) { nums.add(input.readUTF()) }
          documents[meta.id] = IndexedDocument(meta, vec, nums)
        }

        val chunkDocCount = input.readInt()
        repeat(chunkDocCount) {
          val docId = DocumentId(input.readUTF())
          val chunkCount = input.readInt()
          val list = ArrayList<IndexedChunk>(chunkCount)
          repeat(chunkCount) {
            val page = input.readInt()
            val idx = input.readInt()
            val text = input.readUTF()
            val vec = input.readFloatArray()
            list.add(IndexedChunk(DocumentChunk(docId, page, idx, text), vec))
          }
          chunksByDoc[docId] = list
        }

        val insightCount = input.readInt()
        repeat(insightCount) {
          val insight = input.readInsight()
          insights[insight.id] = insight
        }

        val dossierCount = input.readInt()
        repeat(dossierCount) {
          val id = input.readUTF()
          val name = input.readUTF()
          val pinned = input.readBoolean()
          val renamed = input.readBoolean()
          val memberCount = input.readInt()
          val memberIds = List(memberCount) { DocumentId(input.readUTF()) }
          dossiers[id] = Dossier(id, name, memberIds, isPinned = pinned, isUserRenamed = renamed)
        }
        publishFlowsLocked()
      }
    } catch (_: Exception) {
      // Corrupt store file: reset cleanly so the next sync rebuilds from disk.
      fingerprint = null
      documents.clear()
      chunksByDoc.clear()
      insights.clear()
      dossiers.clear()
      publishFlowsLocked()
    }
  }

  private fun persistLocked() {
    val dir = directoryProvider.indexDirectory
    if (!dir.exists()) dir.mkdirs()
    val target = storeFile()
    val tmp = File(dir, "$STORE_FILE_NAME.tmp")

    DataOutputStream(tmp.outputStream().buffered()).use { out ->
      out.writeInt(STORE_MAGIC)
      out.writeInt(STORE_FORMAT_VERSION)

      val fp = fingerprint
      out.writeBoolean(fp != null)
      if (fp != null) {
        out.writeInt(fp.indexVersion)
        out.writeUTF(fp.embedderSignature)
        out.writeInt(fp.embeddingDimension)
        out.writeNullableUtf(fp.mediaStoreVersion)
        out.writeLong(fp.lastMediaStoreGeneration)
      }

      out.writeInt(documents.size)
      for (doc in documents.values) {
        out.writeMetadata(doc.metadata)
        out.writeNullableFloatArray(doc.documentVector)
        out.writeInt(doc.extractedNumbers.size)
        for (num in doc.extractedNumbers) out.writeUTF(num)
      }

      out.writeInt(chunksByDoc.size)
      for ((docId, list) in chunksByDoc) {
        out.writeUTF(docId.relativePath)
        out.writeInt(list.size)
        for (item in list) {
          out.writeInt(item.chunk.pageNumber)
          out.writeInt(item.chunk.chunkIndex)
          out.writeUTF(item.chunk.text)
          out.writeFloatArray(item.vector)
        }
      }

      out.writeInt(insights.size)
      for (insight in insights.values) {
        out.writeInsight(insight)
      }

      out.writeInt(dossiers.size)
      for (dossier in dossiers.values) {
        out.writeUTF(dossier.id)
        out.writeUTF(dossier.name)
        out.writeBoolean(dossier.isPinned)
        out.writeBoolean(dossier.isUserRenamed)
        out.writeInt(dossier.documentIds.size)
        for (docId in dossier.documentIds) out.writeUTF(docId.relativePath)
      }
    }
    if (!tmp.renameTo(target)) {
      tmp.copyTo(target, overwrite = true)
      tmp.delete()
    }
  }

  private fun DataOutputStream.writeNullableUtf(value: String?) {
    writeBoolean(value != null)
    if (value != null) writeUTF(value)
  }

  private fun DataInputStream.readNullableUtf(): String? = if (readBoolean()) readUTF() else null

  private fun DataOutputStream.writeNullableLong(value: Long?) {
    writeBoolean(value != null)
    if (value != null) writeLong(value)
  }

  private fun DataInputStream.readNullableLong(): Long? = if (readBoolean()) readLong() else null

  private fun DataOutputStream.writeNullableInt(value: Int?) {
    writeBoolean(value != null)
    if (value != null) writeInt(value)
  }

  private fun DataInputStream.readNullableInt(): Int? = if (readBoolean()) readInt() else null

  private fun DataOutputStream.writeNullableDouble(value: Double?) {
    writeBoolean(value != null)
    if (value != null) writeDouble(value)
  }

  private fun DataInputStream.readNullableDouble(): Double? = if (readBoolean()) readDouble() else null

  private fun DataOutputStream.writeFloatArray(values: FloatArray) {
    writeInt(values.size)
    for (v in values) writeFloat(v)
  }

  private fun DataInputStream.readFloatArray(): FloatArray {
    val size = readInt()
    return FloatArray(size) { readFloat() }
  }

  private fun DataOutputStream.writeNullableFloatArray(values: FloatArray?) {
    writeBoolean(values != null)
    if (values != null) writeFloatArray(values)
  }

  private fun DataInputStream.readNullableFloatArray(): FloatArray? =
    if (readBoolean()) readFloatArray() else null

  private fun DataOutputStream.writeMetadata(m: DocumentMetadata) {
    writeUTF(m.id.relativePath)
    writeUTF(m.displayName)
    writeUTF(m.type.name)
    writeUTF(m.scanRoot.name)
    writeLong(m.sizeBytes)
    writeLong(m.lastModifiedEpochMillis)
    writeNullableUtf(m.sha256)
    writeNullableLong(m.dHash)
    writeNullableInt(m.imageWidthPx)
    writeNullableInt(m.imageHeightPx)
    writeInt(m.pageCount)
    writeLong(m.mediaStoreGeneration)
    writeNullableLong(m.trashedAtEpochMillis)
  }

  private fun DataInputStream.readMetadata(): DocumentMetadata = DocumentMetadata(
    id = DocumentId(readUTF()),
    displayName = readUTF(),
    type = DocumentType.valueOf(readUTF()),
    scanRoot = ScanRoot.valueOf(readUTF()),
    sizeBytes = readLong(),
    lastModifiedEpochMillis = readLong(),
    sha256 = readNullableUtf(),
    dHash = readNullableLong(),
    imageWidthPx = readNullableInt(),
    imageHeightPx = readNullableInt(),
    pageCount = readInt(),
    mediaStoreGeneration = readLong(),
    trashedAtEpochMillis = readNullableLong(),
  )

  private fun DataOutputStream.writeInsight(insight: Insight) {
    writeUTF(insight.id.value)
    writeUTF(insight.status.name)
    writeLong(insight.createdAtEpochMillis)
    writeNullableLong(insight.notifiedAtEpochMillis)
    when (insight) {
      is Insight.Deadline -> {
        writeByte(INSIGHT_DEADLINE)
        writeDocIdList(insight.documentIds)
        writeUTF(insight.title)
        writeUTF(insight.dueDateIso)
        writeUTF(insight.contextSnippet)
        writeNullableInt(insight.pageNumber)
      }
      is Insight.Duplicate -> {
        writeByte(INSIGHT_DUPLICATE)
        writeUTF(insight.group.kind.name)
        writeUTF(insight.group.suggestedKeepId.relativePath)
        writeFloat(insight.group.similarity)
        writeInt(insight.group.members.size)
        for (member in insight.group.members) writeMetadata(member)
      }
      is Insight.StorageSavings -> {
        writeByte(INSIGHT_STORAGE_SAVINGS)
        writeDocIdList(insight.documentIds)
        writeLong(insight.reclaimableBytes)
        writeInt(insight.duplicateGroupCount)
        writeInt(insight.staleFileCount)
      }
      is Insight.VersionDiff -> {
        writeByte(INSIGHT_VERSION_DIFF)
        writeUTF(insight.previousDocumentId.relativePath)
        writeUTF(insight.latestDocumentId.relativePath)
        writeInt(insight.changedTermsCount)
        writeUTF(insight.summary)
      }
      is Insight.Bill -> {
        writeByte(INSIGHT_BILL)
        writeDocIdList(insight.documentIds)
        writeUTF(insight.title)
        writeLong(insight.amountCents)
        writeUTF(insight.currencyCode)
        writeNullableUtf(insight.dueDateIso)
        writeNullableDouble(insight.percentChangeFromPrevious)
      }
    }
  }

  private fun DataInputStream.readInsight(): Insight {
    val id = InsightId(readUTF())
    val status = InsightStatus.valueOf(readUTF())
    val createdAt = readLong()
    val notifiedAt = readNullableLong()
    return when (readByte().toInt()) {
      INSIGHT_DEADLINE -> Insight.Deadline(
        id = id,
        status = status,
        documentIds = readDocIdList(),
        createdAtEpochMillis = createdAt,
        notifiedAtEpochMillis = notifiedAt,
        title = readUTF(),
        dueDateIso = readUTF(),
        contextSnippet = readUTF(),
        pageNumber = readNullableInt(),
      )
      INSIGHT_DUPLICATE -> {
        val kind = DuplicateKind.valueOf(readUTF())
        val keepId = DocumentId(readUTF())
        val similarity = readFloat()
        val memberCount = readInt()
        val members = List(memberCount) { readMetadata() }
        Insight.Duplicate(
          id = id,
          status = status,
          createdAtEpochMillis = createdAt,
          notifiedAtEpochMillis = notifiedAt,
          group = DuplicateGroup(kind, keepId, members, similarity),
        )
      }
      INSIGHT_STORAGE_SAVINGS -> Insight.StorageSavings(
        id = id,
        status = status,
        documentIds = readDocIdList(),
        createdAtEpochMillis = createdAt,
        notifiedAtEpochMillis = notifiedAt,
        reclaimableBytes = readLong(),
        duplicateGroupCount = readInt(),
        staleFileCount = readInt(),
      )
      INSIGHT_VERSION_DIFF -> Insight.VersionDiff(
        id = id,
        status = status,
        createdAtEpochMillis = createdAt,
        notifiedAtEpochMillis = notifiedAt,
        previousDocumentId = DocumentId(readUTF()),
        latestDocumentId = DocumentId(readUTF()),
        changedTermsCount = readInt(),
        summary = readUTF(),
      )
      INSIGHT_BILL -> Insight.Bill(
        id = id,
        status = status,
        documentIds = readDocIdList(),
        createdAtEpochMillis = createdAt,
        notifiedAtEpochMillis = notifiedAt,
        title = readUTF(),
        amountCents = readLong(),
        currencyCode = readUTF(),
        dueDateIso = readNullableUtf(),
        percentChangeFromPrevious = readNullableDouble(),
      )
      else -> error("Unknown insight type tag")
    }
  }

  private fun DataOutputStream.writeDocIdList(ids: List<DocumentId>) {
    writeInt(ids.size)
    for (id in ids) writeUTF(id.relativePath)
  }

  private fun DataInputStream.readDocIdList(): List<DocumentId> =
    List(readInt()) { DocumentId(readUTF()) }

  private companion object {
    const val STORE_FILE_NAME = "index_v1.bin"
    const val STORE_MAGIC = 0x53464D49 // "SFMI"
    const val STORE_FORMAT_VERSION = 1

    const val INSIGHT_DEADLINE = 1
    const val INSIGHT_DUPLICATE = 2
    const val INSIGHT_STORAGE_SAVINGS = 3
    const val INSIGHT_VERSION_DIFF = 4
    const val INSIGHT_BILL = 5
  }
}
