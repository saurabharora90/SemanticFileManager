package dev.bongballe.data.index

import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.OcrUnavailableException
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultDocumentIndexer
internal constructor(
  private val fileStorage: FileStorageRepository,
  private val extractor: DocumentExtractor,
  private val chunker: TextChunker,
  private val embedder: TextEmbedder,
  private val store: IndexStore,
  private val deadlineExtractor: DeadlineExtractor,
  private val duplicateDetector: DuplicateDetector,
  private val dossierClusterer: DossierClusterer,
  private val ioContext: CoroutineContext,
) : DocumentIndexer {

  @Inject
  constructor(
    fileStorage: FileStorageRepository,
    extractor: DocumentExtractor,
    chunker: TextChunker,
    embedder: TextEmbedder,
    storeHolder: IndexStoreHolder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    fileStorage = fileStorage,
    extractor = extractor,
    chunker = chunker,
    embedder = embedder,
    store = storeHolder.store,
    deadlineExtractor = DeadlineExtractor(),
    duplicateDetector = DuplicateDetector(),
    dossierClusterer = EmbeddingDossierClusterer(),
    ioContext = ioContext,
  )

  private val syncMutex = Mutex()
  private val pendingResync = AtomicBoolean(false)
  private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
  override val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

  override fun markPendingResync() {
    pendingResync.set(true)
  }

  override suspend fun sync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed =
    syncMutex.withLock {
      withContext(ioContext) {
        var passes = 0
        var lastResult: IndexProgress.Completed
        do {
          pendingResync.set(false)
          passes++
          lastResult = runSingleSync(excludedRelativeDirs, nowEpochMillis, syncMode, onProgress)
        } while (pendingResync.getAndSet(false) && passes < MAX_COALESCED_PASSES)
        lastResult
      }
    }

  @Suppress("TooGenericExceptionCaught")
  private suspend fun runSingleSync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed {
    val startMark = TimeSource.Monotonic.markNow()
    logcat(LogPriority.INFO) {
      "Index sync started: mode=$syncMode, excludedDirs=${excludedRelativeDirs.size}"
    }
    try {
      emitProgress(IndexProgress.Scanning(discoveredCount = 0), onProgress)
      // Resolve active embedder backend BEFORE reading/comparing IndexFingerprint.
      val descriptor = embedder.resolveDescriptor()
      logcat(LogPriority.INFO) {
        "Index sync using embedder: signature=${descriptor.modelSignature}, dimension=${descriptor.dimension}"
      }
      val targetFingerprint = IndexFingerprint(
        indexVersion = CURRENT_INDEX_VERSION,
        embedderSignature = descriptor.modelSignature,
        embeddingDimension = descriptor.dimension,
      )
      val existingFingerprint = store.readFingerprint()
      if (existingFingerprint != null && existingFingerprint.requiresReindexComparedTo(targetFingerprint)) {
        logcat(LogPriority.WARN) {
          "Index fingerprint mismatch, clearing index for reindex: " +
            "old=(v=${existingFingerprint.indexVersion}, sig=${existingFingerprint.embedderSignature}, " +
            "dim=${existingFingerprint.embeddingDimension}) " +
            "new=(v=${targetFingerprint.indexVersion}, sig=${targetFingerprint.embedderSignature}, " +
            "dim=${targetFingerprint.embeddingDimension})"
        }
        store.clearAll()
      }

      val allExclusions = FileStorageRepository.DEFAULT_EXCLUDED_RELATIVE_DIRS + excludedRelativeDirs
      val scanned = fileStorage.scanDocuments(allExclusions)
      emitProgress(IndexProgress.Scanning(discoveredCount = scanned.size), onProgress)
      val scannedById = scanned.associateBy { it.id }

      val existingDocs = store.getAllDocuments()
      val removedIds = existingDocs.map { it.metadata.id }.filter { it !in scannedById }
      removedIds.forEach { store.removeDocument(it) }

      val existingById = existingDocs.associateBy { it.metadata.id }
      val toProcess = scanned
        .filter { candidate ->
          val current = existingById[candidate.id]
          current == null ||
            current.metadata.sizeBytes != candidate.sizeBytes ||
            current.metadata.lastModifiedEpochMillis != candidate.lastModifiedEpochMillis ||
            (
              current.metadata.extractionStatus == ExtractionStatus.PENDING &&
                (syncMode == IndexSyncMode.FULL || !isDeferredCameraImage(candidate))
              )
        }
        .sortedBy { if (isDeferredCameraImage(it)) 1 else 0 }
      logcat(LogPriority.INFO) {
        "Index scan diff: mode=$syncMode, scanned=${scanned.size}, toProcess=${toProcess.size}, " +
          "removed=${removedIds.size}"
      }

      var processed = 0
      var ocrUnavailableInPass = false
      val newDeadlinesByDoc = mutableMapOf<DocumentId, List<Insight.Deadline>>()
      val isFullMediaPass = syncMode == IndexSyncMode.FULL
      emitProgress(
        IndexProgress.Indexing(
          processedCount = 0,
          totalCount = toProcess.size,
          isFullMediaPass = isFullMediaPass,
        ),
        onProgress,
      )

      for (candidate in toProcess) {
        coroutineContext.ensureActive()
        val deadlines = indexSingleDocument(
          candidate = candidate,
          nowEpochMillis = nowEpochMillis,
          syncMode = syncMode,
          skipImageOcr = ocrUnavailableInPass,
          onOcrUnavailable = { ocrUnavailableInPass = true },
        )
        if (deadlines != null) {
          newDeadlinesByDoc[candidate.id] = deadlines
        }
        processed++
        emitProgress(
          IndexProgress.Indexing(
            processedCount = processed,
            totalCount = toProcess.size,
            currentDocumentName = candidate.displayName,
            isFullMediaPass = isFullMediaPass,
          ),
          onProgress,
        )
      }

      refreshInsightsAndDossiers(
        nowEpochMillis = nowEpochMillis,
        removedIds = removedIds.toSet(),
        reindexedDeadlines = newDeadlinesByDoc,
      )

      store.writeFingerprint(targetFingerprint)
      val allAfterSync = store.getAllDocuments()
      val deferredCameraCount = allAfterSync.count {
        it.metadata.extractionStatus == ExtractionStatus.PENDING && isDeferredCameraImage(it.metadata)
      }
      val pendingOcrModelCount = allAfterSync.count {
        it.metadata.extractionStatus == ExtractionStatus.PENDING && !isDeferredCameraImage(it.metadata)
      }
      val completed = IndexProgress.Completed(
        indexedCount = toProcess.size,
        skippedCount = (scanned.size - toProcess.size).coerceAtLeast(0),
        removedCount = removedIds.size,
        deferredCameraCount = deferredCameraCount,
        pendingOcrModelCount = pendingOcrModelCount,
      )
      emitProgress(completed, onProgress)
      logcat(LogPriority.INFO) {
        "Index sync completed: mode=$syncMode, indexed=${completed.indexedCount}, skipped=${completed.skippedCount}, " +
          "removed=${completed.removedCount}, deferredCamera=$deferredCameraCount, " +
          "pendingOcr=$pendingOcrModelCount, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      return completed
    } catch (e: CancellationException) {
      logcat(LogPriority.INFO) { "Index sync cancelled" }
      emitProgress(IndexProgress.Idle, onProgress)
      throw e
    } catch (e: Exception) {
      logcat(LogPriority.ERROR) { "Index sync failed: ${e.asLog()}" }
      emitProgress(IndexProgress.Failed(e.message ?: "Indexing failed."), onProgress)
      throw e
    }
  }

  private fun emitProgress(progress: IndexProgress, onProgress: (IndexProgress) -> Unit) {
    _progress.value = progress
    onProgress(progress)
  }

  override suspend fun wipeIndex() {
    syncMutex.withLock {
      withContext(ioContext) {
        logcat(LogPriority.INFO) { "Wiping local semantic index" }
        store.clearAll()
        _progress.value = IndexProgress.Idle
      }
    }
  }

  private suspend fun indexSingleDocument(
    candidate: DocumentMetadata,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    skipImageOcr: Boolean,
    onOcrUnavailable: () -> Unit,
  ): List<Insight.Deadline>? {
    if ((syncMode == IndexSyncMode.IMMEDIATE && isDeferredCameraImage(candidate)) ||
      (skipImageOcr && candidate.type == DocumentType.IMAGE)
    ) {
      store.upsertDocument(
        document = IndexedDocument(
          metadata = candidate.copy(sha256 = null, extractionStatus = ExtractionStatus.PENDING, pageCount = 0),
          documentVector = null,
          extractedNumbers = emptySet(),
        ),
        chunks = emptyList(),
      )
      return emptyList()
    }

    val file = fileStorage.resolveFile(candidate.id)
    val sha256 = fileStorage.computeSha256(candidate.id)
    val imageFingerprint = if (candidate.type == DocumentType.IMAGE) {
      fileStorage.computeImageFingerprint(candidate.id)
    } else {
      null
    }

    val pageCount = try {
      extractor.pageCount(file, candidate.type)
    } catch (e: CancellationException) {
      throw e
    } catch (e: UnsupportedOperationException) {
      logcat(LogPriority.WARN) {
        "Unsupported type for pageCount (${candidate.type}): ${candidate.id.relativePath}: ${e.asLog()}"
      }
      0
    } catch (e: IOException) {
      logcat(LogPriority.WARN) {
        "Skipping doc after pageCount IOException (${candidate.type}): ${candidate.id.relativePath}: ${e.asLog()}"
      }
      return null
    }

    val indexedChunks = mutableListOf<IndexedChunk>()
    val extractedNumbers = LinkedHashSet<String>()
    val deadlines = mutableListOf<Insight.Deadline>()
    var chunkOffset = 0

    // Process PDF pages in bounded 25-page batches so large PDFs never accumulate all pages in RAM.
    if (pageCount > 0) {
      var batchStart = 1
      while (batchStart <= pageCount) {
        val batchEnd = minOf(batchStart + PDF_BATCH_SIZE - 1, pageCount)
        val batchPages = try {
          extractor.extractPages(file, candidate.type, pageRange = batchStart..batchEnd)
        } catch (e: CancellationException) {
          throw e
        } catch (e: OcrUnavailableException) {
          onOcrUnavailable()
          logcat(LogPriority.WARN) {
            "Deferring doc as PENDING after OCR unavailable (script=${e.scriptName}): ${candidate.id.relativePath}"
          }
          store.upsertDocument(
            document = IndexedDocument(
              metadata = candidate.copy(
                sha256 = sha256,
                extractionStatus = ExtractionStatus.PENDING,
                dHash = imageFingerprint?.dHash,
                imageWidthPx = imageFingerprint?.widthPx,
                imageHeightPx = imageFingerprint?.heightPx,
                pageCount = 0,
              ),
              documentVector = null,
              extractedNumbers = emptySet(),
            ),
            chunks = emptyList(),
          )
          return emptyList()
        } catch (e: UnsupportedOperationException) {
          logcat(LogPriority.WARN) {
            "Unsupported type for extractPages (${candidate.type}): ${candidate.id.relativePath} " +
              "pages=$batchStart..$batchEnd: ${e.asLog()}"
          }
          emptyList()
        } catch (e: IOException) {
          logcat(LogPriority.WARN) {
            "Skipping doc after extractPages IOException (${candidate.type}): ${candidate.id.relativePath} " +
              "pages=$batchStart..$batchEnd: ${e.asLog()}"
          }
          return null
        }

        if (batchPages.isNotEmpty()) {
          deadlines.addAll(
            deadlineExtractor.extract(
              documentId = candidate.id,
              displayName = candidate.displayName,
              pages = batchPages,
              nowEpochMillis = nowEpochMillis,
            ),
          )
          batchPages.forEach { page ->
            extractedNumbers.addAll(DuplicateDetector.extractDistinctiveNumbers(page.text))
          }
          val batchChunks = chunker.chunk(candidate.id, batchPages)
          for (chunk in batchChunks) {
            val reindexed = chunk.copy(chunkIndex = chunkOffset++)
            val vec = embedder.embed(
              text = reindexed.text,
              task = EmbeddingTask.RETRIEVAL_DOCUMENT,
              title = candidate.displayName,
            )
            indexedChunks.add(IndexedChunk(reindexed, vec))
          }
        }
        batchStart = batchEnd + 1
      }
    }

    val docVector = if (indexedChunks.isNotEmpty()) {
      VectorMath.meanNormalized(indexedChunks.map { it.vector })
    } else {
      null
    }
    val enrichedMetadata = candidate.copy(
      sha256 = sha256,
      extractionStatus = ExtractionStatus.INDEXED,
      dHash = imageFingerprint?.dHash,
      imageWidthPx = imageFingerprint?.widthPx,
      imageHeightPx = imageFingerprint?.heightPx,
      pageCount = pageCount,
    )
    store.upsertDocument(
      document = IndexedDocument(
        metadata = enrichedMetadata,
        documentVector = docVector,
        extractedNumbers = extractedNumbers,
      ),
      chunks = indexedChunks,
    )
    logcat(LogPriority.DEBUG) {
      "Indexed doc: ${candidate.displayName}, type=${candidate.type}, " +
        "pages=$pageCount, chunks=${indexedChunks.size}, deadlines=${deadlines.size}"
    }
    return deadlines.distinctBy { it.id }
  }

  private fun refreshInsightsAndDossiers(
    nowEpochMillis: Long,
    removedIds: Set<DocumentId>,
    reindexedDeadlines: Map<DocumentId, List<Insight.Deadline>>,
  ) {
    val allDocs = store.getAllDocuments()
    val activeDocIds = allDocs.map { it.metadata.id }.toSet()
    val existingById = store.getAllInsights().associateBy { it.id }

    // Keep surviving deadlines for untouched documents, drop stale/removed ones, add fresh ones.
    val retainedDeadlines = existingById.values
      .filterIsInstance<Insight.Deadline>()
      .filter { deadline ->
        val docId = deadline.documentIds.firstOrNull()
        docId != null && docId in activeDocIds && docId !in removedIds && docId !in reindexedDeadlines
      }
    val freshDeadlines = reindexedDeadlines.values.flatten().distinctBy { it.id }.map { fresh ->
      val prev = existingById[fresh.id]
      if (prev != null) {
        fresh.copy(status = prev.status, notifiedAtEpochMillis = prev.notifiedAtEpochMillis)
      } else {
        fresh
      }
    }

    // Recompute duplicate and storage savings insights from the current corpus, pruning stale ones.
    val duplicateGroups = duplicateDetector.detect(allDocs)
    val duplicateInsights = duplicateGroups.map { group ->
      val sortedPaths = group.members.map { it.id.relativePath }.sorted().joinToString("|")
      val id = InsightId("dup:${group.kind.name}:$sortedPaths")
      val prev = existingById[id]
      Insight.Duplicate(
        id = id,
        status = prev?.status ?: InsightStatus.NEW,
        createdAtEpochMillis = prev?.createdAtEpochMillis ?: nowEpochMillis,
        notifiedAtEpochMillis = prev?.notifiedAtEpochMillis,
        group = group,
      )
    }

    val totalReclaimable = duplicateGroups.sumOf { it.reclaimableBytes }
    val savingsInsight = if (totalReclaimable > 0L) {
      val id = InsightId("savings:global")
      val prev = existingById[id]
      Insight.StorageSavings(
        id = id,
        status = prev?.status ?: InsightStatus.NEW,
        documentIds = duplicateGroups.flatMap { it.members.map { m -> m.id } }.distinct(),
        createdAtEpochMillis = prev?.createdAtEpochMillis ?: nowEpochMillis,
        notifiedAtEpochMillis = prev?.notifiedAtEpochMillis,
        reclaimableBytes = totalReclaimable,
        duplicateGroupCount = duplicateGroups.size,
        staleFileCount = 0,
      )
    } else {
      null
    }

    val combinedInsights = buildList {
      addAll(retainedDeadlines)
      addAll(freshDeadlines)
      addAll(duplicateInsights)
      if (savingsInsight != null) add(savingsInsight)
    }.distinctBy { it.id }
    store.replaceInsights(combinedInsights)

    val chunksByDoc = allDocs.associate { it.metadata.id to store.getChunksForDocument(it.metadata.id) }
    val finalDossiers = store.updateDossiers { existingDossiers ->
      dossierClusterer.buildDossiers(allDocs, chunksByDoc, existingDossiers)
    }
    logcat(LogPriority.INFO) {
      "Refreshed insights and dossiers: docs=${allDocs.size}, retainedDeadlines=${retainedDeadlines.size}, " +
        "freshDeadlines=${freshDeadlines.size}, duplicateGroups=${duplicateGroups.size}, " +
        "reclaimableBytes=$totalReclaimable, dossiers=${finalDossiers.size}"
    }
  }

  internal companion object {
    const val CURRENT_INDEX_VERSION = 3
    const val PDF_BATCH_SIZE = 25
    const val MAX_COALESCED_PASSES = 3

    fun isDeferredCameraImage(metadata: DocumentMetadata): Boolean {
      if (metadata.type != DocumentType.IMAGE) return false
      val lower = metadata.id.relativePath.lowercase(Locale.ROOT)
      return lower.startsWith("dcim/") && !lower.startsWith("dcim/screenshots/")
    }
  }
}
