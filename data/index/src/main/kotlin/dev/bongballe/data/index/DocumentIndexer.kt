package dev.bongballe.data.index

import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.ScanRoot
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface DocumentIndexer {
  val progress: StateFlow<IndexProgress>

  suspend fun sync(
    roots: Set<ScanRoot> = ScanRoot.entries.toSet(),
    nowEpochMillis: Long = System.currentTimeMillis(),
    mediaStoreVersion: String? = null,
    mediaStoreGeneration: Long = 0L,
  ): IndexProgress.Completed

  suspend fun wipeIndex()
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
internal class DefaultDocumentIndexer(
  private val fileStorage: FileStorageRepository,
  private val extractor: DocumentExtractor,
  private val chunker: TextChunker,
  private val embedder: TextEmbedder,
  private val store: IndexStore,
  private val deadlineExtractor: DeadlineExtractor,
  private val duplicateDetector: DuplicateDetector,
  private val dossierClusterer: DossierClusterer,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : DocumentIndexer {

  private val syncMutex = Mutex()
  private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
  override val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

  override suspend fun sync(
    roots: Set<ScanRoot>,
    nowEpochMillis: Long,
    mediaStoreVersion: String?,
    mediaStoreGeneration: Long,
  ): IndexProgress.Completed =
    syncMutex.withLock {
      withContext(ioContext) {
        @Suppress("TooGenericExceptionCaught")
        try {
          val targetFingerprint = IndexFingerprint(
            indexVersion = CURRENT_INDEX_VERSION,
            embedderSignature = embedder.modelSignature,
            embeddingDimension = embedder.dimension,
            mediaStoreVersion = mediaStoreVersion,
            lastMediaStoreGeneration = mediaStoreGeneration,
          )
          val storedFingerprint = store.readFingerprint()
          if (storedFingerprint != null && storedFingerprint.requiresReindexComparedTo(targetFingerprint)) {
            store.clearAll()
          }

          _progress.value = IndexProgress.Scanning()
          val scanned = fileStorage.scanDocuments(roots)
          _progress.value = IndexProgress.Scanning(discoveredCount = scanned.size)

          val existingById = store.getAllDocuments().associateBy { it.metadata.id }
          val scannedIds = scanned.map { it.id }.toSet()

          var removedCount = 0
          for (existingId in existingById.keys) {
            if (existingId !in scannedIds) {
              store.removeDocument(existingId)
              removedCount++
            }
          }

          val toProcess = mutableListOf<DocumentMetadata>()
          var skippedCount = 0
          for (doc in scanned) {
            val prev = existingById[doc.id]?.metadata
            if (prev != null &&
              prev.sizeBytes == doc.sizeBytes &&
              prev.lastModifiedEpochMillis == doc.lastModifiedEpochMillis
            ) {
              skippedCount++
            } else {
              toProcess.add(doc)
            }
          }

          val newInsights = mutableListOf<Insight>()
          var indexedCount = 0

          toProcess.forEachIndexed { idx, candidate ->
            coroutineContext.ensureActive()
            _progress.value = IndexProgress.Indexing(
              processedCount = idx,
              totalCount = toProcess.size,
              currentDocumentName = candidate.displayName,
            )

            val indexed = indexSingleDocument(candidate, nowEpochMillis, newInsights)
            if (indexed) indexedCount++
          }

          val allDocs = store.getAllDocuments()
          val duplicateGroups = duplicateDetector.detect(allDocs)
          for (group in duplicateGroups) {
            val memberKey = group.members.map { it.id.relativePath }.sorted().joinToString("|")
            newInsights.add(
              Insight.Duplicate(
                id = InsightId("duplicate:${group.kind.name}:$memberKey"),
                status = InsightStatus.NEW,
                createdAtEpochMillis = nowEpochMillis,
                group = group,
              ),
            )
          }

          val totalReclaimable = duplicateGroups.sumOf { it.reclaimableBytes }
          if (totalReclaimable > 0L) {
            newInsights.add(
              Insight.StorageSavings(
                id = InsightId("storage_savings:summary"),
                status = InsightStatus.NEW,
                documentIds = duplicateGroups.flatMap { it.members.map { m -> m.id } }.distinct(),
                createdAtEpochMillis = nowEpochMillis,
                reclaimableBytes = totalReclaimable,
                duplicateGroupCount = duplicateGroups.size,
                staleFileCount = 0,
              ),
            )
          }

          if (newInsights.isNotEmpty()) {
            store.upsertInsights(newInsights)
          }

          val chunksByDoc = allDocs.associate { it.metadata.id to store.getChunksForDocument(it.metadata.id) }
          val updatedDossiers = dossierClusterer.buildDossiers(
            documents = allDocs,
            chunksByDoc = chunksByDoc,
            existingDossiers = store.getAllDossiers(),
          )
          store.replaceDossiers(updatedDossiers)
          store.writeFingerprint(targetFingerprint)

          val completed = IndexProgress.Completed(
            indexedCount = indexedCount,
            skippedCount = skippedCount,
            removedCount = removedCount,
          )
          _progress.value = completed
          completed
        } catch (e: CancellationException) {
          _progress.value = IndexProgress.Idle
          throw e
        } catch (e: Exception) {
          _progress.value = IndexProgress.Failed(e.message ?: "Indexing failed.")
          throw e
        }
      }
    }

  override suspend fun wipeIndex() =
    syncMutex.withLock {
      withContext(ioContext) {
        store.clearAll()
        _progress.value = IndexProgress.Idle
      }
    }

  private suspend fun indexSingleDocument(
    candidate: DocumentMetadata,
    nowEpochMillis: Long,
    collectedInsights: MutableList<Insight>,
  ): Boolean {
    val file = fileStorage.resolveFile(candidate.id)
    if (!file.isFile) return false

    val sha256 = fileStorage.computeSha256(candidate.id)
    val imageFingerprint = if (candidate.type == DocumentType.IMAGE) {
      fileStorage.computeImageFingerprint(candidate.id)
    } else {
      null
    }

    val pages = mutableListOf<DocumentPage>()
    val pageCount = if (candidate.type == DocumentType.IMAGE) {
      1
    } else {
      runCatching { extractor.pageCount(file, candidate.type) }.getOrDefault(0)
    }

    if (candidate.type != DocumentType.IMAGE && pageCount > 0) {
      var startPage = 1
      while (startPage <= pageCount) {
        val endPage = minOf(startPage + PDF_PAGE_BATCH_SIZE - 1, pageCount)
        val batch = runCatching {
          extractor.extractPages(file, candidate.type, startPage..endPage)
        }.getOrDefault(emptyList())
        pages.addAll(batch)
        startPage = endPage + 1
      }
    }

    val enrichedMetadata = candidate.copy(
      sha256 = sha256,
      dHash = imageFingerprint?.dHash,
      imageWidthPx = imageFingerprint?.widthPx,
      imageHeightPx = imageFingerprint?.heightPx,
      pageCount = pageCount,
    )

    val chunks = chunker.chunk(enrichedMetadata.id, pages)
    val indexedChunks = chunks.map { chunk ->
      val vector = embedder.embed(
        text = chunk.text,
        task = EmbeddingTask.RETRIEVAL_DOCUMENT,
        title = enrichedMetadata.displayName,
      )
      IndexedChunk(chunk = chunk, vector = vector)
    }

    val docVector = if (indexedChunks.isNotEmpty()) {
      VectorMath.meanNormalized(indexedChunks.map { it.vector })
    } else {
      null
    }
    val extractedNumbers = duplicateDetector.extractSignificantNumbers(
      pages.joinToString("\n") { it.text },
    )

    store.upsertDocument(
      document = IndexedDocument(
        metadata = enrichedMetadata,
        documentVector = docVector,
        extractedNumbers = extractedNumbers,
      ),
      chunks = indexedChunks,
    )

    if (pages.isNotEmpty()) {
      collectedInsights.addAll(deadlineExtractor.extract(enrichedMetadata, pages, nowEpochMillis))
    }
    return true
  }

  private companion object {
    const val CURRENT_INDEX_VERSION = 1
    const val PDF_PAGE_BATCH_SIZE = 25
  }
}
