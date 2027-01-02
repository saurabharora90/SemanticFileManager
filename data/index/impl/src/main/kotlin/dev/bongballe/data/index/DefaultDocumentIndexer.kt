package dev.bongballe.data.index

import dev.bongballe.data.embedding.EmbedderResolution
import dev.bongballe.data.embedding.EmbedderTransientException
import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.isFutureOrTodayDeadline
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
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.UserPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
  private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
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

  private sealed interface ActiveOperation {
    val done: CompletableDeferred<Unit>

    class Sync(
      val job: Job,
      override val done: CompletableDeferred<Unit> = CompletableDeferred(),
      val cancelledByWipe: AtomicBoolean = AtomicBoolean(false),
    ) : ActiveOperation

    class Wipe(override val done: CompletableDeferred<Unit> = CompletableDeferred()) : ActiveOperation
  }

  private val activeOperation = AtomicReference<ActiveOperation?>(null)
  private val pendingResyncMode = AtomicReference<IndexSyncMode?>(null)
  private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
  override val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

  override fun markPendingResync(mode: IndexSyncMode) {
    pendingResyncMode.updateAndGet { current ->
      when {
        current == IndexSyncMode.FULL || mode == IndexSyncMode.FULL -> IndexSyncMode.FULL
        else -> IndexSyncMode.IMMEDIATE
      }
    }
  }

  override suspend fun sync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    ocrEnabled: Boolean,
    preferencesProvider: (suspend () -> UserPreferences)?,
    clockMillis: (() -> Long)?,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed = withContext(ioContext) {
    while (true) {
      coroutineContext.ensureActive()
      when (val current = activeOperation.get()) {
        null -> {
          val result = tryRunSync(
            excludedRelativeDirs = excludedRelativeDirs,
            nowEpochMillis = nowEpochMillis,
            syncMode = syncMode,
            ocrEnabled = ocrEnabled,
            preferencesProvider = preferencesProvider,
            clockMillis = clockMillis,
            onProgress = onProgress,
          )
          if (result != null) {
            return@withContext result
          }
        }
        is ActiveOperation.Sync -> {
          current.done.await()
          if (current.cancelledByWipe.get()) {
            throw CancellationException("Index sync cancelled for wipe")
          }
        }
        is ActiveOperation.Wipe -> {
          current.done.await()
        }
      }
    }
    @Suppress("UNREACHABLE_CODE")
    error("Unreachable")
  }

  private suspend fun tryRunSync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    ocrEnabled: Boolean,
    preferencesProvider: (suspend () -> UserPreferences)?,
    clockMillis: (() -> Long)?,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed? = coroutineScope {
    val done = CompletableDeferred<Unit>()
    val syncJob = async(start = CoroutineStart.LAZY) {
      runCoalescedSync(
        excludedRelativeDirs = excludedRelativeDirs,
        nowEpochMillis = nowEpochMillis,
        syncMode = syncMode,
        ocrEnabled = ocrEnabled,
        preferencesProvider = preferencesProvider,
        clockMillis = clockMillis,
        onProgress = onProgress,
      )
    }
    val op = ActiveOperation.Sync(job = syncJob, done = done)
    syncJob.invokeOnCompletion {
      activeOperation.compareAndSet(op, null)
      done.complete(Unit)
    }
    if (activeOperation.compareAndSet(null, op)) {
      syncJob.start()
      syncJob.await()
    } else {
      syncJob.cancel()
      null
    }
  }

  private suspend fun runCoalescedSync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    ocrEnabled: Boolean,
    preferencesProvider: (suspend () -> UserPreferences)?,
    clockMillis: (() -> Long)?,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed {
    var passes = 0
    var passSyncMode = syncMode
    var lastResult: IndexProgress.Completed
    var anyPassWasInitial = false
    var totalIndexed = 0
    while (true) {
      coroutineContext.ensureActive()
      pendingResyncMode.set(null)
      passes++
      val livePrefs = preferencesProvider?.invoke()
      val passExcludedDirs = livePrefs?.excludedRelativeDirs ?: excludedRelativeDirs
      val passOcrEnabled = livePrefs?.ocrEnabled ?: ocrEnabled
      val passNow = clockMillis?.invoke() ?: nowEpochMillis
      lastResult = runSingleSync(
        excludedRelativeDirs = passExcludedDirs,
        nowEpochMillis = passNow,
        syncMode = passSyncMode,
        ocrEnabled = passOcrEnabled,
        onProgress = onProgress,
      )
      if (lastResult.isInitialIndex) anyPassWasInitial = true
      totalIndexed += lastResult.indexedCount
      val queuedMode = pendingResyncMode.getAndSet(null)
      if (queuedMode == null || passes >= MAX_COALESCED_PASSES) break
      passSyncMode = if (queuedMode == IndexSyncMode.FULL) IndexSyncMode.FULL else syncMode
    }
    return if (anyPassWasInitial && !lastResult.isInitialIndex) {
      lastResult.copy(
        isInitialIndex = true,
        indexedCount = maxOf(lastResult.indexedCount, totalIndexed),
      )
    } else {
      lastResult
    }
  }

  @Suppress("TooGenericExceptionCaught")
  private suspend fun runSingleSync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    ocrEnabled: Boolean,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed {
    val startMark = TimeSource.Monotonic.markNow()
    logcat(LogPriority.INFO) {
      "Index sync started: mode=$syncMode, ocrEnabled=$ocrEnabled, excludedDirs=${excludedRelativeDirs.size}"
    }
    try {
      emitProgress(IndexProgress.Scanning(discoveredCount = 0), onProgress)
      val existingFingerprint = store.readFingerprint()
      val isInitialIndex = existingFingerprint == null

      // Resolve active embedder backend BEFORE comparing or mutating IndexFingerprint.
      val descriptor = resolveEmbedderDescriptor(existingFingerprint)
      val embedEnabled = descriptor != null
      logcat(LogPriority.INFO) {
        if (descriptor != null) {
          "Index sync using embedder: signature=${descriptor.modelSignature}, dimension=${descriptor.dimension}"
        } else {
          "Index sync running in keyword-only BM25 mode (embedder unavailable)"
        }
      }

      val targetFingerprint = IndexFingerprint(
        indexVersion = CURRENT_INDEX_VERSION,
        embedderSignature = descriptor?.modelSignature,
        embeddingDimension = descriptor?.dimension ?: 0,
        dossierVersion = CURRENT_DOSSIER_VERSION,
        insightVersion = CURRENT_INSIGHT_VERSION,
      )
      val cleared = existingFingerprint != null && existingFingerprint.requiresReindexComparedTo(targetFingerprint)
      val resumeIncomplete = existingFingerprint != null && !existingFingerprint.isComplete
      val needsDossierRefresh =
        existingFingerprint != null && existingFingerprint.requiresDossierRefreshComparedTo(targetFingerprint)
      val needsInsightRefresh =
        existingFingerprint != null && existingFingerprint.requiresInsightRefreshComparedTo(targetFingerprint)
      val allExclusions = FileStorageRepository.DEFAULT_EXCLUDED_RELATIVE_DIRS + excludedRelativeDirs
      val scanned = fileStorage.scanDocuments(allExclusions)
      if (cleared) {
        logcat(LogPriority.WARN) {
          "Index fingerprint mismatch, clearing index boxes (preserving dossiers/insights): " +
            "old=(v=${existingFingerprint.indexVersion}, sig=${existingFingerprint.embedderSignature}, " +
            "dim=${existingFingerprint.embeddingDimension}) " +
            "new=(v=${targetFingerprint.indexVersion}, sig=${targetFingerprint.embedderSignature}, " +
            "dim=${targetFingerprint.embeddingDimension})"
        }
        store.clearIndexForReindex()
      }
      emitProgress(IndexProgress.Scanning(discoveredCount = scanned.size), onProgress)
      val scannedById = scanned.associateBy { it.id }
      val sizeCounts = scanned.groupingBy { it.sizeBytes }.eachCount()

      val existingMetaList = store.getAllDocumentMetadata()
      val removedIds = existingMetaList.map { it.id }.filter { it !in scannedById }
      val existingById = existingMetaList.associateBy { it.id }
      val toProcess = scanned
        .filter { candidate ->
          val current = existingById[candidate.id]
          current == null ||
            current.sizeBytes != candidate.sizeBytes ||
            current.lastModifiedEpochMillis != candidate.lastModifiedEpochMillis ||
            (
              current.extractionStatus == ExtractionStatus.PENDING &&
                (syncMode == IndexSyncMode.FULL || !isDeferredCameraImage(candidate))
              ) ||
            (
              ocrEnabled &&
                current.extractionStatus == ExtractionStatus.METADATA_ONLY &&
                (candidate.type == DocumentType.IMAGE || candidate.type == DocumentType.PDF) &&
                (syncMode == IndexSyncMode.FULL || !isDeferredCameraImage(candidate))
              ) ||
            (
              ocrEnabled &&
                current.hasUnocredPages &&
                candidate.type == DocumentType.PDF
              )
        }
        .sortedBy { if (isDeferredCameraImage(it)) 1 else 0 }
      logcat(LogPriority.INFO) {
        "Index scan diff: mode=$syncMode, scanned=${scanned.size}, toProcess=${toProcess.size}, " +
          "removed=${removedIds.size}"
      }

      var markedIncomplete = false
      fun markSyncIncompleteIfNeeded() {
        if (!markedIncomplete) {
          store.writeFingerprint(targetFingerprint.copy(isComplete = false))
          markedIncomplete = true
        }
      }

      if (cleared ||
        resumeIncomplete ||
        existingFingerprint == null ||
        toProcess.isNotEmpty() ||
        removedIds.isNotEmpty() ||
        needsDossierRefresh ||
        needsInsightRefresh
      ) {
        markSyncIncompleteIfNeeded()
      }

      if (removedIds.isNotEmpty()) {
        coroutineContext.ensureActive()
        store.removeDocuments(removedIds)
      }

      val toProcessIds = toProcess.map { it.id }.toSet()
      val backfilledCount = backfillCollidingSha256(
        scanned = scanned,
        existingById = existingById,
        sizeCounts = sizeCounts,
        toProcessIds = toProcessIds,
        syncMode = syncMode,
        onBeforeWrite = ::markSyncIncompleteIfNeeded,
      )
      if (!cleared &&
        !resumeIncomplete &&
        !needsDossierRefresh &&
        !needsInsightRefresh &&
        existingFingerprint != null &&
        toProcess.isEmpty() &&
        removedIds.isEmpty() &&
        backfilledCount == 0
      ) {
        pruneExpiredDeadlinesIfNeeded(nowEpochMillis)
        val counts = countDeferredDocuments(existingMetaList)
        val completed = IndexProgress.Completed(
          indexedCount = 0,
          skippedCount = scanned.size,
          removedCount = 0,
          deferredCameraCount = counts.first,
          pendingOcrModelCount = counts.second,
        )
        emitProgress(completed, onProgress)
        return completed
      }

      var processed = 0
      var ocrUnavailableInPass = false
      val isFullMediaPass = syncMode == IndexSyncMode.FULL
      if (toProcess.isNotEmpty()) {
        val docsWithExistingDeadlines = store.getAllInsights()
          .asSequence()
          .filterIsInstance<Insight.Deadline>()
          .mapNotNullTo(HashSet()) { it.documentIds.firstOrNull() }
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
          indexSingleDocument(
            candidate = candidate,
            nowEpochMillis = nowEpochMillis,
            syncMode = syncMode,
            ocrEnabled = ocrEnabled,
            embedEnabled = embedEnabled,
            hasSizeCollision = (sizeCounts[candidate.sizeBytes] ?: 0) >= 2,
            hasExistingDeadlines = candidate.id in docsWithExistingDeadlines,
            skipImageOcr = ocrUnavailableInPass,
            onOcrUnavailable = { ocrUnavailableInPass = true },
          )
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
      }

      coroutineContext.ensureActive()
      val counts = refreshInsightsAndDossiers(
        nowEpochMillis = nowEpochMillis,
        removedIds = removedIds.toSet(),
      )

      coroutineContext.ensureActive()
      store.writeFingerprint(targetFingerprint)
      val completed = IndexProgress.Completed(
        indexedCount = toProcess.size,
        skippedCount = (scanned.size - toProcess.size).coerceAtLeast(0),
        removedCount = removedIds.size,
        deferredCameraCount = counts.first,
        pendingOcrModelCount = counts.second,
        isInitialIndex = isInitialIndex,
      )
      emitProgress(completed, onProgress)
      logcat(LogPriority.INFO) {
        "Index sync completed: mode=$syncMode, indexed=${completed.indexedCount}, skipped=${completed.skippedCount}, " +
          "removed=${completed.removedCount}, deferredCamera=${counts.first}, pendingOcr=${counts.second}, " +
          "backfilledSha=$backfilledCount, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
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

  override suspend fun getIndexedMetadata(): List<DocumentMetadata> = withContext(ioContext) {
    store.getAllDocumentMetadata()
  }

  override suspend fun getStats(): IndexStats = withContext(ioContext) {
    store.getIndexStats()
  }

  override suspend fun wipeIndex() = withContext(ioContext) {
    val wipeOp = ActiveOperation.Wipe()
    var cancelledSync: ActiveOperation.Sync? = null
    var acquired = false
    while (!acquired) {
      coroutineContext.ensureActive()
      when (val current = activeOperation.get()) {
        null -> acquired = activeOperation.compareAndSet(null, wipeOp)
        is ActiveOperation.Sync -> if (activeOperation.compareAndSet(current, wipeOp)) {
          cancelledSync = current
          acquired = true
        }
        is ActiveOperation.Wipe -> {
          current.done.await()
          return@withContext
        }
      }
    }

    var syncUnwound = cancelledSync == null
    try {
      pendingResyncMode.set(null)
      if (cancelledSync != null) {
        logcat(LogPriority.INFO) { "Cancelling in-flight index sync before wipe" }
        cancelledSync.cancelledByWipe.set(true)
        cancelledSync.job.cancel(CancellationException("Index sync cancelled for wipe"))
        cancelledSync.done.await()
        syncUnwound = true
      }
      pendingResyncMode.set(null)
      logcat(LogPriority.INFO) { "Wiping local semantic index" }
      store.clearAll()
      _progress.value = IndexProgress.Idle
    } finally {
      if (!syncUnwound && cancelledSync != null) {
        withContext(NonCancellable) {
          cancelledSync.done.await()
        }
      }
      activeOperation.compareAndSet(wipeOp, null)
      wipeOp.done.complete(Unit)
    }
  }

  private suspend fun resolveEmbedderDescriptor(
    existingFingerprint: IndexFingerprint?,
  ): dev.bongballe.data.embedding.EmbedderDescriptor? {
    val resolution = embedder.resolveDescriptor(allowDownload = true)
    return when (resolution) {
      is EmbedderResolution.Ready -> resolution.descriptor
      EmbedderResolution.Unavailable -> null
      is EmbedderResolution.TransientError -> {
        if (existingFingerprint?.embedderSignature != null) {
          logcat(LogPriority.WARN) {
            "Preserving existing vector index after transient embedder error: ${resolution.cause?.asLog()}"
          }
          throw EmbedderTransientException(
            "Embedding backend transiently unavailable; preserving existing index.",
            resolution.cause,
          )
        }
        logcat(LogPriority.WARN) {
          "No existing vector index; proceeding in keyword-only mode after transient embedder error"
        }
        null
      }
    }
  }

  private suspend fun backfillCollidingSha256(
    scanned: List<DocumentMetadata>,
    existingById: Map<DocumentId, DocumentMetadata>,
    sizeCounts: Map<Long, Int>,
    toProcessIds: Set<DocumentId>,
    syncMode: IndexSyncMode,
    onBeforeWrite: () -> Unit = {},
  ): Int {
    val updates = LinkedHashMap<DocumentId, String>()
    for (candidate in scanned) {
      coroutineContext.ensureActive()
      val existing = existingById[candidate.id]
      if (candidate.id !in toProcessIds &&
        existing != null &&
        existing.sha256 == null &&
        !(
          syncMode == IndexSyncMode.IMMEDIATE && existing.extractionStatus == ExtractionStatus.PENDING &&
            isDeferredCameraImage(candidate)
          ) &&
        shouldHashForDuplicateDetection(candidate, (sizeCounts[candidate.sizeBytes] ?: 0) >= 2)
      ) {
        val digest = computeSha256OrNull(candidate.id)
        if (digest != null) {
          updates[candidate.id] = digest
        }
      }
    }
    if (updates.isNotEmpty()) {
      onBeforeWrite()
      store.updateDocumentSha256Batch(updates)
    }
    return updates.size
  }

  private suspend fun indexSingleDocument(
    candidate: DocumentMetadata,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    ocrEnabled: Boolean,
    embedEnabled: Boolean,
    hasSizeCollision: Boolean,
    hasExistingDeadlines: Boolean,
    skipImageOcr: Boolean,
    onOcrUnavailable: () -> Unit,
  ) {
    if ((syncMode == IndexSyncMode.IMMEDIATE && isDeferredCameraImage(candidate)) ||
      (ocrEnabled && skipImageOcr && candidate.type == DocumentType.IMAGE)
    ) {
      store.upsertDocument(
        document = IndexedDocument(
          metadata = candidate.copy(sha256 = null, extractionStatus = ExtractionStatus.PENDING, pageCount = 0),
          documentVector = null,
          extractedNumbers = emptySet(),
        ),
        chunks = emptyList(),
        deadlines = if (hasExistingDeadlines) emptyList() else null,
      )
      return
    }

    val sha256 = if (shouldHashForDuplicateDetection(candidate, hasSizeCollision)) {
      computeSha256OrNull(candidate.id)
    } else {
      null
    }

    if (candidate.type == DocumentType.OTHER) {
      persistMetadataOnly(
        candidate,
        sha256,
        ExtractionStatus.METADATA_ONLY,
        clearExistingDeadlines = hasExistingDeadlines,
      )
      return
    }

    val file = fileStorage.resolveFile(candidate.id)
    val imageFingerprint = if (candidate.type == DocumentType.IMAGE) {
      fileStorage.computeImageFingerprint(candidate.id)
    } else {
      null
    }

    if (!ocrEnabled && candidate.type == DocumentType.IMAGE) {
      persistMetadataOnly(
        candidate,
        sha256,
        ExtractionStatus.METADATA_ONLY,
        imageFingerprint,
        clearExistingDeadlines = hasExistingDeadlines,
      )
      return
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
    } catch (e: SecurityException) {
      logcat(LogPriority.WARN) {
        "Persisting FAILED status after encrypted PDF SecurityException: ${candidate.id.relativePath}: ${e.asLog()}"
      }
      persistMetadataOnly(
        candidate,
        sha256,
        ExtractionStatus.FAILED,
        imageFingerprint,
        clearExistingDeadlines = hasExistingDeadlines,
      )
      return
    } catch (e: IOException) {
      logcat(LogPriority.WARN) {
        "Persisting FAILED status after pageCount IOException (${candidate.type}): " +
          "${candidate.id.relativePath}: ${e.asLog()}"
      }
      persistMetadataOnly(
        candidate,
        sha256,
        ExtractionStatus.FAILED,
        imageFingerprint,
        clearExistingDeadlines = hasExistingDeadlines,
      )
      return
    }

    val indexedChunks = mutableListOf<IndexedChunk>()
    val extractedNumbers = LinkedHashSet<String>()
    val deadlines = mutableListOf<Insight.Deadline>()
    var chunkOffset = 0
    var extractedPageCount = 0
    var inspectedSubject = false
    var documentSubjectHint: String? = null

    // Process PDF pages in bounded 25-page batches so large PDFs never accumulate all pages in RAM.
    if (pageCount > 0) {
      var batchStart = 1
      while (batchStart <= pageCount) {
        coroutineContext.ensureActive()
        val batchEnd = minOf(batchStart + PDF_BATCH_SIZE - 1, pageCount)
        val batchPages = try {
          extractor.extractPages(
            file = file,
            type = candidate.type,
            pageRange = batchStart..batchEnd,
            ocrEnabled = ocrEnabled,
          )
        } catch (e: CancellationException) {
          throw e
        } catch (e: OcrUnavailableException) {
          onOcrUnavailable()
          logcat(LogPriority.WARN) {
            "Deferring doc as PENDING after OCR unavailable (script=${e.scriptName}): ${candidate.id.relativePath}"
          }
          persistMetadataOnly(
            candidate,
            sha256,
            ExtractionStatus.PENDING,
            imageFingerprint,
            clearExistingDeadlines = hasExistingDeadlines,
          )
          return
        } catch (e: UnsupportedOperationException) {
          logcat(LogPriority.WARN) {
            "Unsupported type for extractPages (${candidate.type}): ${candidate.id.relativePath} " +
              "pages=$batchStart..$batchEnd: ${e.asLog()}"
          }
          emptyList()
        } catch (e: SecurityException) {
          logcat(LogPriority.WARN) {
            "Persisting FAILED status after extractPages SecurityException: " +
              "${candidate.id.relativePath} pages=$batchStart..$batchEnd: ${e.asLog()}"
          }
          persistMetadataOnly(
            candidate,
            sha256,
            ExtractionStatus.FAILED,
            imageFingerprint,
            clearExistingDeadlines = hasExistingDeadlines,
          )
          return
        } catch (e: IOException) {
          logcat(LogPriority.WARN) {
            "Persisting FAILED status after extractPages IOException (${candidate.type}): " +
              "${candidate.id.relativePath} pages=$batchStart..$batchEnd: ${e.asLog()}"
          }
          persistMetadataOnly(
            candidate,
            sha256,
            ExtractionStatus.FAILED,
            imageFingerprint,
            clearExistingDeadlines = hasExistingDeadlines,
          )
          return
        }

        if (batchPages.isNotEmpty()) {
          extractedPageCount += batchPages.count { it.text.isNotBlank() }
          val fallbackToPageSubject = if (!inspectedSubject && batchPages.any { it.text.isNotBlank() }) {
            documentSubjectHint = deadlineExtractor.extractDocumentSubject(batchPages)
            inspectedSubject = true
            false
          } else {
            !inspectedSubject
          }
          deadlines.addAll(
            deadlineExtractor.extract(
              documentId = candidate.id,
              displayName = candidate.displayName,
              pages = batchPages,
              nowEpochMillis = nowEpochMillis,
              documentSubjectHint = documentSubjectHint,
              fallbackToPageSubject = fallbackToPageSubject,
            ),
          )
          batchPages.forEach { page ->
            extractedNumbers.addAll(DuplicateDetector.extractDistinctiveNumbers(page.text))
          }
          val batchChunks = chunker.chunk(candidate.id, batchPages)
          for (chunk in batchChunks) {
            coroutineContext.ensureActive()
            val reindexed = chunk.copy(chunkIndex = chunkOffset++)
            val vec = if (embedEnabled) {
              embedder.embed(
                text = reindexed.text,
                task = EmbeddingTask.RETRIEVAL_DOCUMENT,
                title = DossierNamingRules.meaningfulEmbeddingTitle(candidate.displayName),
              )
            } else {
              null
            }
            indexedChunks.add(IndexedChunk(reindexed, vec))
          }
        }
        batchStart = batchEnd + 1
      }
    }

    val hasUnocredPages = !ocrEnabled && candidate.type == DocumentType.PDF && extractedPageCount < pageCount
    val status = if (!ocrEnabled && candidate.type == DocumentType.PDF && indexedChunks.isEmpty()) {
      ExtractionStatus.METADATA_ONLY
    } else {
      ExtractionStatus.INDEXED
    }
    val nonNullVectors = indexedChunks.mapNotNull { it.vector }
    val docVector = if (nonNullVectors.isNotEmpty()) {
      VectorMath.meanNormalized(nonNullVectors)
    } else {
      null
    }
    val enrichedMetadata = candidate.copy(
      sha256 = sha256,
      extractionStatus = status,
      dHash = imageFingerprint?.dHash,
      imageWidthPx = imageFingerprint?.widthPx,
      imageHeightPx = imageFingerprint?.heightPx,
      pageCount = pageCount,
      hasUnocredPages = hasUnocredPages,
    )
    val distinctDeadlines = deadlines.distinctBy { it.id }
    store.upsertDocument(
      document = IndexedDocument(
        metadata = enrichedMetadata,
        documentVector = docVector,
        extractedNumbers = extractedNumbers,
      ),
      chunks = indexedChunks,
      deadlines = if (distinctDeadlines.isNotEmpty() || hasExistingDeadlines) distinctDeadlines else null,
    )
    logcat(LogPriority.DEBUG) {
      "Indexed doc: ${candidate.displayName}, type=${candidate.type}, " +
        "pages=$pageCount, chunks=${indexedChunks.size}, deadlines=${deadlines.size}"
    }
  }

  private suspend fun computeSha256OrNull(id: DocumentId): String? =
    try {
      fileStorage.computeSha256(id)
    } catch (e: CancellationException) {
      throw e
    } catch (_: IOException) {
      null
    }

  private fun shouldHashForDuplicateDetection(metadata: DocumentMetadata, hasSizeCollision: Boolean): Boolean =
    metadata.sizeBytes > 0L &&
      hasSizeCollision &&
      (metadata.type != DocumentType.OTHER || metadata.sizeBytes <= MAX_OTHER_HASH_BYTES)

  private fun persistMetadataOnly(
    candidate: DocumentMetadata,
    sha256: String?,
    status: ExtractionStatus,
    imageFingerprint: dev.bongballe.data.files.ImageFingerprint? = null,
    clearExistingDeadlines: Boolean = false,
  ) {
    val metadata = candidate.copy(
      sha256 = sha256,
      extractionStatus = status,
      dHash = imageFingerprint?.dHash,
      imageWidthPx = imageFingerprint?.widthPx,
      imageHeightPx = imageFingerprint?.heightPx,
      pageCount = 0,
    )
    store.upsertDocument(
      document = IndexedDocument(
        metadata = metadata,
        documentVector = null,
        extractedNumbers = emptySet(),
      ),
      chunks = emptyList(),
      deadlines = if (clearExistingDeadlines) emptyList() else null,
    )
  }

  private fun pruneExpiredDeadlinesIfNeeded(nowEpochMillis: Long) {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneIdProvider()).toLocalDate()
    var removed = 0
    store.updateInsights { existing ->
      val filtered = existing.filter { insight ->
        insight !is Insight.Deadline || isFutureOrTodayDeadline(insight.dueDateIso, today)
      }
      removed = existing.size - filtered.size
      filtered
    }
    if (removed > 0) {
      logcat(LogPriority.INFO) { "Pruned expired deadlines on no-op sync: removed=$removed" }
    }
  }

  private fun refreshInsightsAndDossiers(
    nowEpochMillis: Long,
    removedIds: Set<DocumentId>,
  ): Pair<Int, Int> {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneIdProvider()).toLocalDate()
    val allDocs = store.getAllDocuments()
    val activeDocIds = allDocs.map { it.metadata.id }.toSet()

    // Compute CPU-heavy duplicate groups and stale docs outside the write transaction.
    val duplicateGroups = duplicateDetector.detect(allDocs)
    val staleDocs = allDocs.filter { doc ->
      !doc.metadata.isTrashed &&
        doc.metadata.sizeBytes >= CleanupRepository.DEFAULT_LARGE_FILE_BYTES &&
        nowEpochMillis - doc.metadata.lastModifiedEpochMillis >= CleanupRepository.DEFAULT_STALE_DURATION_MILLIS
    }
    var retainedDeadlineCount = 0
    var totalReclaimable = 0L
    store.updateInsights { existing ->
      val existingById = existing.associateBy { it.id }
      val retainedDeadlines = existing
        .filterIsInstance<Insight.Deadline>()
        .filter { deadline ->
          val docId = deadline.documentIds.firstOrNull()
          docId != null &&
            docId in activeDocIds &&
            docId !in removedIds &&
            isFutureOrTodayDeadline(deadline.dueDateIso, today)
        }
      retainedDeadlineCount = retainedDeadlines.size
      val duplicateInsights = duplicateGroups.map { group ->
        val id = duplicateInsightId(group)
        val prev = existingById[id]
        Insight.Duplicate(
          id = id,
          status = prev?.status ?: InsightStatus.NEW,
          createdAtEpochMillis = prev?.createdAtEpochMillis ?: nowEpochMillis,
          notifiedAtEpochMillis = prev?.notifiedAtEpochMillis,
          group = group,
        )
      }
      val activeDuplicateInsights = duplicateInsights.filter {
        it.status != InsightStatus.DISMISSED && it.status != InsightStatus.DONE
      }
      totalReclaimable = activeDuplicateInsights.sumOf { it.group.reclaimableBytes }
      val savingsInsight = if (totalReclaimable > 0L || staleDocs.isNotEmpty()) {
        val id = InsightId("savings:global")
        val prev = existingById[id] as? Insight.StorageSavings
        val hasNewSavings = prev != null && (
          totalReclaimable > prev.reclaimableBytes ||
            activeDuplicateInsights.size > prev.duplicateGroupCount ||
            staleDocs.size > prev.staleFileCount
          )
        val status = if (prev != null &&
          (prev.status == InsightStatus.DISMISSED || prev.status == InsightStatus.DONE) &&
          hasNewSavings
        ) {
          InsightStatus.NEW
        } else {
          prev?.status ?: InsightStatus.NEW
        }
        Insight.StorageSavings(
          id = id,
          status = status,
          documentIds = (
            activeDuplicateInsights.flatMap { it.group.members.map { m -> m.id } } +
              staleDocs.map { it.metadata.id }
            ).distinct(),
          createdAtEpochMillis = prev?.createdAtEpochMillis ?: nowEpochMillis,
          notifiedAtEpochMillis = prev?.notifiedAtEpochMillis,
          reclaimableBytes = totalReclaimable,
          duplicateGroupCount = activeDuplicateInsights.size,
          staleFileCount = staleDocs.size,
        )
      } else {
        null
      }
      buildList {
        addAll(retainedDeadlines)
        addAll(duplicateInsights)
        if (savingsInsight != null) add(savingsInsight)
      }.distinctBy { it.id }
    }

    // Single vector-free query for leading chunk texts, filtering clustering inputs to text-bearing INDEXED docs.
    val leadingTextsByDoc = store.getLeadingChunkTextsByDocument(maxChunksPerDoc = 2)
    val clusterableDocs = allDocs.filter { doc ->
      doc.metadata.extractionStatus == ExtractionStatus.INDEXED &&
        (doc.documentVector != null || !leadingTextsByDoc[doc.metadata.id].isNullOrEmpty())
    }
    val preparedCandidates = dossierClusterer.prepareCandidates(
      documents = clusterableDocs,
      chunkTextsByDoc = leadingTextsByDoc,
    )
    val finalDossiers = store.updateDossiers { existingDossiers ->
      dossierClusterer.reconcile(
        prepared = preparedCandidates,
        existingDossiers = existingDossiers,
        allActiveDocIds = activeDocIds,
      )
    }
    logcat(LogPriority.INFO) {
      "Refreshed insights and dossiers: docs=${allDocs.size}, clusterable=${clusterableDocs.size}, " +
        "retainedDeadlines=$retainedDeadlineCount, duplicateGroups=${duplicateGroups.size}, " +
        "reclaimableBytes=$totalReclaimable, dossiers=${finalDossiers.size}"
    }
    return countDeferredDocuments(allDocs.map { it.metadata })
  }

  private fun countDeferredDocuments(docs: List<DocumentMetadata>): Pair<Int, Int> {
    var deferredCamera = 0
    var pendingOcr = 0
    for (metadata in docs) {
      if (metadata.extractionStatus == ExtractionStatus.PENDING) {
        if (isDeferredCameraImage(metadata)) {
          deferredCamera++
        } else {
          pendingOcr++
        }
      }
    }
    return deferredCamera to pendingOcr
  }

  internal companion object {
    const val CURRENT_INDEX_VERSION = 5
    const val CURRENT_DOSSIER_VERSION = 2
    const val CURRENT_INSIGHT_VERSION = 2
    const val PDF_BATCH_SIZE = 25
    const val MAX_COALESCED_PASSES = 3
    const val MAX_OTHER_HASH_BYTES = 100L * 1024L * 1024L

    fun isDeferredCameraImage(metadata: DocumentMetadata): Boolean {
      if (metadata.type != DocumentType.IMAGE) return false
      val lower = metadata.id.relativePath.lowercase(Locale.ROOT)
      return lower.startsWith("dcim/") && !lower.startsWith("dcim/screenshots/")
    }
  }
}
