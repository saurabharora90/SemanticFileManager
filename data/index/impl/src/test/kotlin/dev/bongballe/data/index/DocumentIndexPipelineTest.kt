package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.DeterministicHashEmbedder
import dev.bongballe.data.files.DefaultFileStorageRepository
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.ImageFingerprinter
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.libs.extract.DefaultDocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.Insight
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentIndexPipelineTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private lateinit var storageRoot: File
  private lateinit var obxDir: File
  private lateinit var fileStorage: DefaultFileStorageRepository
  private lateinit var store: ObjectBoxIndexStore
  private lateinit var indexer: DefaultDocumentIndexer
  private lateinit var searchRepo: DefaultSearchRepository
  private lateinit var insightRepo: DefaultInsightRepository
  private lateinit var dossierRepo: DefaultDossierRepository

  @Before
  fun setUp() {
    storageRoot = tempFolder.newFolder("storage")
    obxDir = tempFolder.newFolder("objectbox_db")
    store = ObjectBoxIndexStore(obxDir, Dispatchers.Unconfined)
    fileStorage = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = File(storageRoot, ".semantic_file_manager_trash")
      },
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
    )
    val embedder = DeterministicHashEmbedder()
    indexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = embedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    searchRepo = DefaultSearchRepository(store, embedder, Dispatchers.Unconfined)
    insightRepo = DefaultInsightRepository(store, Dispatchers.Unconfined)
    dossierRepo = DefaultDossierRepository(store, Dispatchers.Unconfined)
  }

  @After
  fun tearDown() {
    store.close()
  }

  @Test
  fun sync_scansCustomFoldersAndRespectsExcludedDirectories(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val excludedDir = File(docsDir, "Private").apply { mkdirs() }
    val dlDir = File(storageRoot, "Download").apply { mkdirs() }
    val customDir = File(storageRoot, "Taxes").apply { mkdirs() }

    File(docsDir, "lease.txt").writeText("Apartment lease expires on 2027-06-30. Monthly rent $2,400.")
    File(excludedDir, "secret.txt").writeText("Secret personal diary due 2027-01-01.")
    File(dlDir, "receipt.txt").writeText("Grocery store receipt total $54.10.")
    File(customDir, "return.txt").writeText("Annual tax return summary.")

    indexer.sync(
      excludedRelativeDirs = setOf("Documents/Private"),
      nowEpochMillis = 1_000L,
    )

    assertThat(store.getAllDocuments().map { it.metadata.id.relativePath })
      .containsExactly("Documents/lease.txt", "Download/receipt.txt", "Taxes/return.txt")

    // Hybrid HNSW search finds lease.txt and deduplicates per document.
    val hits = searchRepo.search("apartment lease monthly rent")
    assertThat(hits.map { it.documentId.relativePath }).contains("Documents/lease.txt")
    assertThat(hits.map { it.documentId }.distinct()).hasSize(hits.size)
  }

  @Test
  fun deletingDocument_prunesStaleDeadlineInsights(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val bill = File(docsDir, "bill.txt").apply {
      writeText("Electric bill payment due 2027-03-15 for $92.50.")
    }

    indexer.sync(nowEpochMillis = 1_000L)
    val initialDeadlines = insightRepo.observeInsights().first().filterIsInstance<Insight.Deadline>()
    assertThat(initialDeadlines).hasSize(1)

    bill.delete()
    indexer.sync(nowEpochMillis = 2_000L)
    val afterDelete = insightRepo.observeInsights().first().filterIsInstance<Insight.Deadline>()
    assertThat(afterDelete).isEmpty()
  }

  @Test
  fun dossierMergeAndInstantSearchByDossierName_workAtomically(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "w2.txt").writeText("W-2 wage statement")
    File(docsDir, "1099.txt").writeText("1099 interest statement")
    indexer.sync(nowEpochMillis = 1_000L)

    store.replaceDossiers(
      listOf(
        Dossier(id = "d1", name = "W2 Forms", documentIds = listOf(DocumentId("Documents/w2.txt"))),
        Dossier(id = "d2", name = "Bank 1099", documentIds = listOf(DocumentId("Documents/1099.txt"))),
      ),
    )

    val merged = dossierRepo.mergeDossiers(listOf("d1", "d2"), "Taxes 2026")
    assertThat(merged.name).isEqualTo("Taxes 2026")
    assertThat(merged.isUserRenamed).isTrue()
    assertThat(merged.documentIds).hasSize(2)

    val instant = searchRepo.instantSearch("Taxes")
    assertThat(instant.map { it.id.relativePath })
      .containsExactly("Documents/w2.txt", "Documents/1099.txt")
  }

  @Test
  fun dossierMerge_preservesFirstSourceIdOrderDeduplicatesDocsAndRetainsPinned(): Unit = runBlocking {
    val docA = DocumentId("Documents/a.txt")
    val docB = DocumentId("Documents/b.txt")
    val docC = DocumentId("Documents/c.txt")
    store.replaceDossiers(
      listOf(
        Dossier(id = "d1", name = "First", documentIds = listOf(docA, docB), isPinned = false),
        Dossier(id = "d2", name = "Second", documentIds = listOf(docB), isPinned = false),
        Dossier(id = "d3", name = "Third", documentIds = listOf(docC), isPinned = true),
      ),
    )

    val merged = dossierRepo.mergeDossiers(listOf("d2", "d1", "d3"), "  Combined  ")
    assertThat(merged.id).isEqualTo("d2")
    assertThat(merged.name).isEqualTo("Combined")
    assertThat(merged.isPinned).isTrue()
    assertThat(merged.isUserRenamed).isTrue()
    assertThat(merged.documentIds).containsExactly(docB, docA, docC).inOrder()

    val persisted = dossierRepo.observeDossiers().first()
    assertThat(persisted).containsExactly(merged)
  }

  @Test
  fun dossierMerge_rejectsPartialMergeWhenAnySourceIsMissing(): Unit = runBlocking {
    val d1 = Dossier(id = "d1", name = "First", documentIds = listOf(DocumentId("Documents/a.txt")))
    val d2 = Dossier(id = "d2", name = "Second", documentIds = listOf(DocumentId("Documents/b.txt")))
    store.replaceDossiers(listOf(d1, d2))

    var threw = false
    try {
      dossierRepo.mergeDossiers(listOf("d1", "d2", "d-missing"), "Combined")
    } catch (_: IllegalArgumentException) {
      threw = true
    }

    assertThat(threw).isTrue()
    assertThat(dossierRepo.observeDossiers().first()).containsExactly(d1, d2)
  }

  @Test
  fun dossierCrud_createAddAndRemoveDocumentDropsEmptyDossier(): Unit = runBlocking {
    val first = DocumentId("Documents/a.pdf")
    val second = DocumentId("Download/b.pdf")

    val created = dossierRepo.createDossier("Apartment", listOf(first))
    assertThat(created.name).isEqualTo("Apartment")
    assertThat(created.isUserRenamed).isTrue()
    assertThat(created.documentIds).containsExactly(first)

    dossierRepo.addDocumentToDossier(created.id, second)
    // Re-adding the same document is a no-op.
    dossierRepo.addDocumentToDossier(created.id, second)
    assertThat(dossierRepo.observeDossiers().first().single().documentIds)
      .containsExactly(first, second)

    dossierRepo.removeDocumentFromDossier(created.id, first)
    assertThat(dossierRepo.observeDossiers().first().single().documentIds)
      .containsExactly(second)

    // Removing the last document removes the empty dossier.
    dossierRepo.removeDocumentFromDossier(created.id, second)
    assertThat(dossierRepo.observeDossiers().first()).isEmpty()
  }

  @Test
  fun coldStart_observeInsightsAndDossiersHydrateFromPersistedStoreWithoutSync(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "policy.txt").writeText("Insurance policy renewal due 2027-08-20.")
    indexer.sync(nowEpochMillis = 1_000L)
    store.replaceDossiers(
      listOf(Dossier(id = "d-home", name = "Home", documentIds = listOf(DocumentId("Documents/policy.txt")))),
    )

    // Simulate process death by closing and reopening a fresh ObjectBoxIndexStore on the same dir.
    store.close()
    store = ObjectBoxIndexStore(obxDir, Dispatchers.Unconfined)
    val coldInsightRepo = DefaultInsightRepository(store, Dispatchers.Unconfined)
    val coldDossierRepo = DefaultDossierRepository(store, Dispatchers.Unconfined)

    val persistedInsights = coldInsightRepo.observeInsights().first()
    val persistedDossiers = coldDossierRepo.observeDossiers().first()

    assertThat(persistedInsights.filterIsInstance<Insight.Deadline>()).hasSize(1)
    assertThat(persistedDossiers.map { it.name }).containsExactly("Home")
  }

  @Test
  fun multiBatchPdf_deduplicatesRepeatedDeadlinesAcross25PageBatches(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "long_contract.pdf").writeText("placeholder pdf bytes")

    val multiPageExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 30

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> {
        val range = pageRange ?: 1..30
        return range.map { pageNum ->
          val text = if (pageNum == 1 || pageNum == 28) {
            "Lease payment due 2027-09-01 for $2,500."
          } else {
            "Standard contract clause on page $pageNum."
          }
          dev.bongballe.libs.model.DocumentPage(pageNumber = pageNum, text = text)
        }
      }

      override suspend fun extractPageLayoutForRedaction(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageNumber: Int,
      ): dev.bongballe.libs.model.DocumentPage? = null
    }

    val batchIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = multiPageExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    batchIndexer.sync(nowEpochMillis = 1_000L)
    val deadlines = insightRepo.observeInsights().first().filterIsInstance<Insight.Deadline>()
    assertThat(deadlines).hasSize(1)
    assertThat(deadlines.first().dueDateIso).isEqualTo("2027-09-01")
  }

  @Test
  fun fullSync_fastPathsRemainingImagesAfterOcrUnavailableException(): Unit = runBlocking {
    val shotsDir = File(storageRoot, "DCIM/Screenshots").apply { mkdirs() }
    File(shotsDir, "shot_1.png").writeText("img1")
    File(shotsDir, "shot_2.png").writeText("img2")
    File(shotsDir, "shot_3.png").writeText("img3")

    val fingerprintCalls = mutableListOf<String>()
    val extractCalls = mutableListOf<String>()
    val trackingStorage = object : dev.bongballe.data.files.FileStorageRepository by fileStorage {
      override suspend fun computeImageFingerprint(id: DocumentId): dev.bongballe.data.files.ImageFingerprint? {
        fingerprintCalls.add(id.relativePath)
        return null
      }
    }
    val failingOcrExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 1

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> {
        extractCalls.add(file.name)
        throw dev.bongballe.libs.extract.OcrUnavailableException("OCR model missing", "DEVANAGARI")
      }

      override suspend fun extractPageLayoutForRedaction(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageNumber: Int,
      ): dev.bongballe.libs.model.DocumentPage? = null
    }

    val ocrIndexer = DefaultDocumentIndexer(
      fileStorage = trackingStorage,
      extractor = failingOcrExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    val completed = ocrIndexer.sync(
      nowEpochMillis = 1_000L,
      syncMode = dev.bongballe.libs.model.IndexSyncMode.FULL,
    )

    assertThat(fingerprintCalls).hasSize(1)
    assertThat(extractCalls).hasSize(1)
    assertThat(completed.pendingOcrModelCount).isEqualTo(3)
    assertThat(completed.deferredCameraCount).isEqualTo(0)
    val statuses = store.getAllDocuments().map { it.metadata.extractionStatus }
    assertThat(statuses).containsExactly(
      dev.bongballe.libs.model.ExtractionStatus.PENDING,
      dev.bongballe.libs.model.ExtractionStatus.PENDING,
      dev.bongballe.libs.model.ExtractionStatus.PENDING,
    )
  }

  @Test
  fun sync_shortCircuitsNoOpPersistsMetadataOnlyAndFailedAndComputesStaleFileCount(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "archive.zip").writeText("zip bytes")
    File(docsDir, "broken.pdf").writeText("corrupt pdf")
    val bigStale = File(docsDir, "huge_old.txt").apply {
      writeText("large stale document content")
    }
    var extractorCallsForBroken = 0
    val flakyExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int {
        if (file.name == "broken.pdf") {
          extractorCallsForBroken++
          throw java.io.IOException("Corrupt or encrypted PDF")
        }
        return if (type == dev.bongballe.libs.model.DocumentType.TEXT) 1 else 0
      }

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> =
        if (file.name == "huge_old.txt") {
          listOf(dev.bongballe.libs.model.DocumentPage(1, "Quarterly archive summary"))
        } else {
          emptyList()
        }

      override suspend fun extractPageLayoutForRedaction(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageNumber: Int,
      ): dev.bongballe.libs.model.DocumentPage? = null
    }
    val fakeLargeStorage = object : dev.bongballe.data.files.FileStorageRepository by fileStorage {
      override suspend fun scanDocuments(
        excludedRelativeDirs: Set<String>,
      ): List<dev.bongballe.libs.model.DocumentMetadata> =
        fileStorage.scanDocuments(excludedRelativeDirs).map { meta ->
          if (meta.displayName == bigStale.name) {
            meta.copy(sizeBytes = CleanupRepository.DEFAULT_LARGE_FILE_BYTES + 1L, lastModifiedEpochMillis = 1_000L)
          } else {
            meta
          }
        }
    }
    val customIndexer = DefaultDocumentIndexer(
      fileStorage = fakeLargeStorage,
      extractor = flakyExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    val now = 1_000L + CleanupRepository.DEFAULT_STALE_DURATION_MILLIS + 10_000L
    val first = customIndexer.sync(nowEpochMillis = now)
    assertThat(first.indexedCount).isEqualTo(3)
    assertThat(extractorCallsForBroken).isEqualTo(1)
    assertThat(store.getDocument(DocumentId("Documents/archive.zip"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.METADATA_ONLY)
    assertThat(store.getDocument(DocumentId("Documents/broken.pdf"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.FAILED)

    val savings = insightRepo.observeInsights().first().filterIsInstance<Insight.StorageSavings>()
    assertThat(savings).hasSize(1)
    assertThat(savings.first().staleFileCount).isEqualTo(1)

    // Modify insight sentinel to confirm no-op sync skips refreshInsightsAndDossiers().
    val sentinel = Insight.StorageSavings(
      id = dev.bongballe.libs.model.InsightId("savings:global"),
      status = dev.bongballe.libs.model.InsightStatus.DISMISSED,
      documentIds = listOf(DocumentId("Documents/sentinel.txt")),
      createdAtEpochMillis = now,
      reclaimableBytes = 0L,
      duplicateGroupCount = 0,
      staleFileCount = 99,
    )
    store.replaceInsights(listOf(sentinel))

    val second = customIndexer.sync(nowEpochMillis = now + 5_000L)
    assertThat(second.indexedCount).isEqualTo(0)
    assertThat(second.skippedCount).isEqualTo(3)
    assertThat(extractorCallsForBroken).isEqualTo(1)
    val stillSentinel = store.getAllInsights().single() as Insight.StorageSavings
    assertThat(stillSentinel.status).isEqualTo(dev.bongballe.libs.model.InsightStatus.DISMISSED)
    assertThat(stillSentinel.staleFileCount).isEqualTo(99)
  }

  @Test
  fun rrfSearch_findsKeywordMatchesWithNullDescriptorAndUnrelatedVector(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "notice.txt").writeText("Unique zephyr renewal confirmation code ZX-9042.")
    File(docsDir, "other.txt").writeText("Routine weekly grocery shopping list.")

    val nullEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) =
        dev.bongballe.data.embedding.EmbedderResolution.Unavailable
      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray = error("Should not call embed when descriptor is null")
    }
    val keywordIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = nullEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    val keywordSearch = DefaultSearchRepository(store, nullEmbedder, Dispatchers.Unconfined)
    keywordIndexer.sync(nowEpochMillis = 1_000L)

    val kwHits = keywordSearch.search("zephyr ZX-9042")
    assertThat(kwHits.map { it.documentId.relativePath }).containsExactly("Documents/notice.txt")
    assertThat(kwHits.first().semanticScore).isEqualTo(0f)
    assertThat(kwHits.first().keywordScore).isGreaterThan(0f)

    // Verify dual-path RRF still surfaces notice.txt even when vector query returns an orthogonal vector.
    val orthogonalEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) =
        dev.bongballe.data.embedding.EmbedderResolution.Ready(
          dev.bongballe.data.embedding.EmbedderDescriptor("fake_v1", 256),
        )
      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray = FloatArray(256).apply {
        this[if (task == dev.bongballe.data.embedding.EmbeddingTask.RETRIEVAL_QUERY) 1 else 0] = 1f
      }
    }
    val hybridIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = orthogonalEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    val hybridSearch = DefaultSearchRepository(store, orthogonalEmbedder, Dispatchers.Unconfined)
    hybridIndexer.sync(nowEpochMillis = 2_000L)

    val rrfHits = hybridSearch.search("zephyr ZX-9042")
    assertThat(rrfHits.map { it.documentId.relativePath }).containsExactly("Documents/notice.txt")
  }

  @Test
  fun sync_defersCameraPhotosPreservesUserStateAndHandlesErrors(): Unit = runBlocking {
    val cameraDir = File(storageRoot, "DCIM/Camera").apply { mkdirs() }
    val shotDir = File(storageRoot, "DCIM/Screenshots").apply { mkdirs() }
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(cameraDir, "IMG_001.jpg").writeText("camera bytes")
    File(shotDir, "shot.png").writeText("screenshot bytes")
    File(docsDir, "locked.pdf").writeText("encrypted")
    File(docsDir, "unique.bin").writeText("unique binary payload")
    val hashCalls = mutableListOf<String>()
    val trackingStorage = object : dev.bongballe.data.files.FileStorageRepository by fileStorage {
      override suspend fun computeSha256(id: DocumentId): String {
        hashCalls.add(id.relativePath)
        return fileStorage.computeSha256(id)
      }
    }
    val testExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = when {
        file.name == "locked.pdf" -> throw SecurityException("Password protected")
        type == dev.bongballe.libs.model.DocumentType.IMAGE -> 1
        else -> 0
      }

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> = when (file.name) {
        "shot.png" -> throw dev.bongballe.libs.extract.OcrUnavailableException("Not ready", "DEVANAGARI")
        else -> listOf(dev.bongballe.libs.model.DocumentPage(1, "Camera photo receipt"))
      }
    }

    var mode = dev.bongballe.data.embedding.EmbedderResolution.Ready(
      dev.bongballe.data.embedding.EmbedderDescriptor("v1", 256),
    ) as dev.bongballe.data.embedding.EmbedderResolution
    val switchEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) = mode
      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray = FloatArray(256).apply { this[0] = 1f }
    }
    val testIndexer = DefaultDocumentIndexer(
      fileStorage = trackingStorage,
      extractor = testExtractor,
      chunker = TextChunker(),
      embedder = switchEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    val immediate = testIndexer.sync(
      nowEpochMillis = 1_000L,
      syncMode = dev.bongballe.libs.model.IndexSyncMode.IMMEDIATE,
    )
    assertThat(immediate.deferredCameraCount).isEqualTo(1)
    assertThat(immediate.pendingOcrModelCount).isEqualTo(1)
    assertThat(store.getDocument(DocumentId("Documents/locked.pdf"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.FAILED)
    assertThat(store.getDocument(DocumentId("DCIM/Camera/IMG_001.jpg"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.PENDING)
    assertThat(store.getDocument(DocumentId("DCIM/Screenshots/shot.png"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.PENDING)
    // Unique-size OTHER binary must not be hashed.
    assertThat(hashCalls).doesNotContain("Documents/unique.bin")

    // User dossier survives legitimate reindex; transient error must NOT wipe existing vector index.
    val userDossier = dev.bongballe.libs.model.Dossier(
      id = "user-keep",
      name = "My Vault",
      documentIds = listOf(DocumentId("Documents/unique.bin")),
      isPinned = true,
      isUserRenamed = true,
    )
    store.replaceDossiers(listOf(userDossier))

    mode = dev.bongballe.data.embedding.EmbedderResolution.TransientError(IllegalStateException("BUSY"))
    org.junit.Assert.assertThrows(dev.bongballe.data.embedding.EmbedderTransientException::class.java) {
      runBlocking { testIndexer.sync(nowEpochMillis = 2_000L) }
    }
    assertThat(store.readFingerprint()?.embedderSignature).isEqualTo("v1")
    assertThat(store.getAllDocuments()).hasSize(4)

    // Legitimate embedder change clears docs/chunks via clearIndexForReindex while preserving user dossiers.
    mode = dev.bongballe.data.embedding.EmbedderResolution.Ready(
      dev.bongballe.data.embedding.EmbedderDescriptor("v2", 256),
    )
    testIndexer.sync(nowEpochMillis = 3_000L, syncMode = dev.bongballe.libs.model.IndexSyncMode.FULL)
    assertThat(store.readFingerprint()?.embedderSignature).isEqualTo("v2")
    assertThat(store.getAllDossiers().map { it.id }).containsExactly("user-keep")

    // Index dup_a.bin alone first so its stored sha256 is null (unique size), then add same-size
    // dup_b.bin WITHOUT modifying dup_a.bin to verify backfillCollidingSha256 hashes unmodified files.
    File(docsDir, "dup_a.bin").writeText("12345678")
    testIndexer.sync(nowEpochMillis = 4_000L, syncMode = dev.bongballe.libs.model.IndexSyncMode.FULL)
    assertThat(store.getDocument(DocumentId("Documents/dup_a.bin"))?.metadata?.sha256).isNull()

    hashCalls.clear()
    File(docsDir, "dup_b.bin").writeText("abcdefgh")
    val backfillSync = testIndexer.sync(nowEpochMillis = 5_000L, syncMode = dev.bongballe.libs.model.IndexSyncMode.FULL)
    assertThat(backfillSync.indexedCount).isEqualTo(3)
    assertThat(backfillSync.skippedCount).isEqualTo(3)
    assertThat(hashCalls.count { it == "Documents/dup_a.bin" }).isEqualTo(1)
    assertThat(hashCalls.count { it == "Documents/dup_b.bin" }).isEqualTo(1)
    assertThat(store.getDocument(DocumentId("Documents/dup_a.bin"))?.metadata?.sha256).isNotNull()
  }

  @Test
  fun observeInsightsAndDossiers_emitLiveUpdatesAndClearAllOnInjectedIoContext(): Unit = runBlocking {
    val dispatchedOnIo = java.util.concurrent.atomic.AtomicInteger(0)
    val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "test-obx-io-thread")
    }
    val trackingDispatcher = object : CoroutineDispatcher() {
      override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
        dispatchedOnIo.incrementAndGet()
        ioExecutor.execute(block)
      }
    }
    val liveDir = tempFolder.newFolder("objectbox_live_db")
    val liveStore = ObjectBoxIndexStore(liveDir, trackingDispatcher)
    val liveInsightRepo = DefaultInsightRepository(liveStore, trackingDispatcher)
    val liveDossierRepo = DefaultDossierRepository(liveStore, trackingDispatcher)
    try {
      withTimeout(5_000L) {
        val insightEmissions = Channel<List<Insight>>(Channel.UNLIMITED)
        val dossierEmissions = Channel<List<Dossier>>(Channel.UNLIMITED)
        val insightJob = launch {
          liveInsightRepo.observeInsights(includeDismissed = true).collect { insightEmissions.trySend(it) }
        }
        val dossierJob = launch {
          liveDossierRepo.observeDossiers().collect { dossierEmissions.trySend(it) }
        }
        try {
          assertThat(insightEmissions.receive()).isEmpty()
          assertThat(dossierEmissions.receive()).isEmpty()
          assertThat(dispatchedOnIo.get()).isGreaterThan(0)

          val docId = DocumentId("Documents/lease.pdf")
          val insight = Insight.Deadline(
            id = dev.bongballe.libs.model.InsightId("ins-live-1"),
            status = dev.bongballe.libs.model.InsightStatus.NEW,
            documentIds = listOf(docId),
            createdAtEpochMillis = 1_000L,
            title = "Lease renewal",
            dueDateIso = "2027-09-01",
            contextSnippet = "Lease expires",
          )
          liveStore.replaceInsights(listOf(insight))
          val afterInsert = insightEmissions.receive()
          assertThat(afterInsert.map { it.id }).containsExactly(insight.id)
          assertThat(afterInsert.single().status).isEqualTo(dev.bongballe.libs.model.InsightStatus.NEW)

          liveInsightRepo.updateStatus(insight.id, dev.bongballe.libs.model.InsightStatus.DISMISSED)
          val afterStatus = insightEmissions.receive()
          assertThat(afterStatus.single().status).isEqualTo(dev.bongballe.libs.model.InsightStatus.DISMISSED)

          val created = liveDossierRepo.createDossier("Lease", listOf(docId))
          val afterCreate = dossierEmissions.receive()
          assertThat(afterCreate.map { it.name }).containsExactly("Lease")

          liveDossierRepo.renameDossier(created.id, "Housing")
          val afterRename = dossierEmissions.receive()
          assertThat(afterRename.map { it.name }).containsExactly("Housing")

          liveStore.clearAll()
          assertThat(insightEmissions.receive()).isEmpty()
          assertThat(dossierEmissions.receive()).isEmpty()
        } finally {
          withContext(NonCancellable) {
            insightJob.cancel()
            dossierJob.cancel()
            insightJob.join()
            dossierJob.join()
          }
        }
      }
    } finally {
      liveStore.close()
      ioExecutor.shutdownNow()
    }
  }

  @Test
  fun ocrToggleStatsAndEnrichedLabels_behaveCorrectly(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val shotDir = File(storageRoot, "Pictures/Screenshots").apply { mkdirs() }
    File(docsDir, "guide.txt").writeText("User guide with renewal date 2027-06-15.")
    File(shotDir, "receipt.png").writeText("png-bytes")
    var ocrCalls = 0
    val trackingExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 1

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> =
        if (type == dev.bongballe.libs.model.DocumentType.IMAGE) {
          if (ocrEnabled) {
            ocrCalls++
            listOf(dev.bongballe.libs.model.DocumentPage(1, "Receipt total 42.00"))
          } else {
            emptyList()
          }
        } else {
          listOf(dev.bongballe.libs.model.DocumentPage(1, file.readText()))
        }
    }
    val customIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = trackingExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    customIndexer.sync(nowEpochMillis = 1_000L, ocrEnabled = false)
    assertThat(ocrCalls).isEqualTo(0)
    assertThat(store.getDocument(DocumentId("Pictures/Screenshots/receipt.png"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.METADATA_ONLY)

    val statsDisabled = customIndexer.getStats()
    assertThat(statsDisabled.totalDocumentCount).isEqualTo(2)
    assertThat(statsDisabled.indexedDocumentCount).isEqualTo(1)
    assertThat(statsDisabled.metadataOnlyCount).isEqualTo(1)
    assertThat(statsDisabled.totalChunkCount).isAtLeast(1L)
    assertThat(statsDisabled.indexSizeBytes).isGreaterThan(0L)

    // Re-enabling OCR re-processes METADATA_ONLY images without wiping digital docs.
    customIndexer.sync(nowEpochMillis = 2_000L, ocrEnabled = true)
    assertThat(ocrCalls).isEqualTo(1)
    assertThat(store.getDocument(DocumentId("Pictures/Screenshots/receipt.png"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.INDEXED)

    // Enriched label updates auto dossier, skips user-renamed dossier, and survives unchanged clustering.
    val guideId = DocumentId("Documents/guide.txt")
    val receiptId = DocumentId("Pictures/Screenshots/receipt.png")
    val autoDossier = dev.bongballe.libs.model.Dossier(
      id = "dos-auto",
      name = "Auto Name",
      documentIds = listOf(guideId),
    )
    val userDossier = dev.bongballe.libs.model.Dossier(
      id = "dos-user",
      name = "User Vault",
      documentIds = listOf(receiptId),
      isUserRenamed = true,
    )
    store.replaceDossiers(listOf(autoDossier, userDossier))

    val context = dossierRepo.getLabelContext(listOf(guideId))
    assertThat(context.documentTitles).containsExactly("guide.txt")
    assertThat(context.excerpts).hasSize(1)

    assertThat(dossierRepo.applyEnrichedLabel("dos-auto", "Renewals")).isTrue()
    assertThat(dossierRepo.applyEnrichedLabel("dos-user", "Should Ignore")).isFalse()

    val updatedAuto = store.getAllDossiers().first { it.id == "dos-auto" }
    assertThat(updatedAuto.name).isEqualTo("Renewals")
    assertThat(updatedAuto.isLlmLabeled).isTrue()
    assertThat(store.getAllDossiers().first { it.id == "dos-user" }.name).isEqualTo("User Vault")

    // Clusterer preserves LLM label when cluster membership is unchanged, resets when membership grows.
    val clusterer = EmbeddingDossierClusterer()
    val guideDoc = store.getDocument(guideId)!!
    val guideCopyId = DocumentId("Documents/guide_copy.txt")
    val guideCopyDoc = IndexedDocument(
      metadata = guideDoc.metadata.copy(id = guideCopyId, displayName = "guide_copy.txt"),
      documentVector = guideDoc.documentVector?.copyOf(),
      extractedNumbers = guideDoc.extractedNumbers,
    )
    val guideThirdId = DocumentId("Documents/guide_v3.txt")
    val guideThirdDoc = IndexedDocument(
      metadata = guideDoc.metadata.copy(id = guideThirdId, displayName = "guide_v3.txt"),
      documentVector = guideDoc.documentVector?.copyOf(),
      extractedNumbers = guideDoc.extractedNumbers,
    )
    val twoDocAuto = updatedAuto.copy(documentIds = listOf(guideId, guideCopyId))
    val preserved = clusterer.buildDossiers(
      documents = listOf(guideDoc, guideCopyDoc),
      chunkTextsByDoc = mapOf(
        guideId to listOf("User guide with renewal date"),
        guideCopyId to listOf("User guide with renewal date"),
      ),
      existingDossiers = listOf(twoDocAuto),
      allActiveDocIds = setOf(guideId, guideCopyId, receiptId),
    )
    assertThat(preserved.single().name).isEqualTo("Renewals")
    assertThat(preserved.single().isLlmLabeled).isTrue()

    val expanded = clusterer.buildDossiers(
      documents = listOf(guideDoc, guideCopyDoc, guideThirdDoc),
      chunkTextsByDoc = mapOf(
        guideId to listOf("User guide with renewal date"),
        guideCopyId to listOf("User guide with renewal date"),
        guideThirdId to listOf("User guide with renewal date"),
      ),
      existingDossiers = listOf(twoDocAuto),
      allActiveDocIds = setOf(guideId, guideCopyId, guideThirdId, receiptId),
    )
    assertThat(expanded.single().isLlmLabeled).isFalse()

    dossierRepo.renameDossier("dos-auto", "My Renewals")
    val renamed = store.getAllDossiers().first { it.id == "dos-auto" }
    assertThat(renamed.isUserRenamed).isTrue()
    assertThat(renamed.isLlmLabeled).isFalse()
    assertThat(renamed.enrichmentAttempted).isFalse()
  }

  @Test
  fun coalescedResync_rereadsLivePreferencesAndClockMidSync(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val secretDir = File(storageRoot, "Secret").apply { mkdirs() }
    File(docsDir, "public.txt").writeText("Public notes")
    File(secretDir, "private.txt").writeText("Private notes")

    var livePrefs = dev.bongballe.libs.model.UserPreferences(excludedRelativeDirs = emptySet(), ocrEnabled = false)
    var clockValue = 1_000L
    var queuedMidSync = false
    val seenOcrFlags = mutableListOf<Boolean>()
    lateinit var coalescedIndexer: DefaultDocumentIndexer
    val trackingExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 1

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> {
        seenOcrFlags.add(ocrEnabled)
        if (!queuedMidSync && file.name == "public.txt") {
          queuedMidSync = true
          File(docsDir, "public_copy.txt").writeText("Public notes")
          livePrefs =
            dev.bongballe.libs.model.UserPreferences(excludedRelativeDirs = setOf("Secret"), ocrEnabled = true)
          clockValue = 2_000L
          coalescedIndexer.markPendingResync(dev.bongballe.libs.model.IndexSyncMode.FULL)
        }
        return listOf(dev.bongballe.libs.model.DocumentPage(1, file.readText()))
      }
    }
    coalescedIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = trackingExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    coalescedIndexer.sync(
      excludedRelativeDirs = emptySet(),
      nowEpochMillis = 500L,
      syncMode = dev.bongballe.libs.model.IndexSyncMode.IMMEDIATE,
      ocrEnabled = false,
      preferencesProvider = { livePrefs },
      clockMillis = { clockValue },
    )

    assertThat(queuedMidSync).isTrue()
    assertThat(store.getDocument(DocumentId("Documents/public.txt"))).isNotNull()
    assertThat(store.getDocument(DocumentId("Secret/private.txt"))).isNull()
    assertThat(seenOcrFlags).containsExactly(false, false, true)
    val dupInsight = store.getAllInsights().filterIsInstance<Insight.Duplicate>().single()
    assertThat(dupInsight.createdAtEpochMillis).isEqualTo(2_000L)
  }

  @Test
  fun mixedPdf_reOcrsOnceWhenOcrIsReEnabled(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "mixed.pdf").writeText("mixed pdf placeholder")
    var ocrPasses = 0
    val mixedExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 2

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> = if (ocrEnabled) {
        ocrPasses++
        listOf(
          dev.bongballe.libs.model.DocumentPage(1, "Digital page one"),
          dev.bongballe.libs.model.DocumentPage(2, "Scanned page two"),
        )
      } else {
        listOf(
          dev.bongballe.libs.model.DocumentPage(1, "Digital page one"),
          dev.bongballe.libs.model.DocumentPage(2, ""),
        )
      }
    }
    val mixedIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = mixedExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    mixedIndexer.sync(nowEpochMillis = 1_000L, ocrEnabled = false)
    val first = checkNotNull(store.getDocument(DocumentId("Documents/mixed.pdf"))?.metadata)
    assertThat(first.extractionStatus).isEqualTo(dev.bongballe.libs.model.ExtractionStatus.INDEXED)
    assertThat(first.hasUnocredPages).isTrue()
    assertThat(ocrPasses).isEqualTo(0)

    mixedIndexer.sync(nowEpochMillis = 2_000L, ocrEnabled = true)
    val second = checkNotNull(store.getDocument(DocumentId("Documents/mixed.pdf"))?.metadata)
    assertThat(second.hasUnocredPages).isFalse()
    assertThat(ocrPasses).isEqualTo(1)

    // Subsequent sync skips already-OCRed mixed PDF.
    mixedIndexer.sync(nowEpochMillis = 3_000L, ocrEnabled = true)
    assertThat(ocrPasses).isEqualTo(1)
  }

  @Test
  fun clusterer_preservesLlmLabelWhenExistingMembershipIsUnsorted(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "a_file.txt").writeText("Shared lease terms and conditions.")
    File(docsDir, "z_file.txt").writeText("Shared lease terms and conditions.")
    indexer.sync(nowEpochMillis = 1_000L)

    val aId = DocumentId("Documents/a_file.txt")
    val zId = DocumentId("Documents/z_file.txt")
    val aDoc = checkNotNull(store.getDocument(aId))
    val zDoc = checkNotNull(store.getDocument(zId))
    val unsortedExisting = dev.bongballe.libs.model.Dossier(
      id = "dos-unsorted",
      name = "Lease Pack",
      documentIds = listOf(zId, aId),
      isLlmLabeled = true,
      enrichmentAttempted = true,
    )

    val reconciled = EmbeddingDossierClusterer().buildDossiers(
      documents = listOf(aDoc, zDoc),
      chunkTextsByDoc = mapOf(
        aId to listOf("Shared lease terms and conditions."),
        zId to listOf("Shared lease terms and conditions."),
      ),
      existingDossiers = listOf(unsortedExisting),
      allActiveDocIds = setOf(aId, zId),
    )

    assertThat(reconciled.single().name).isEqualTo("Lease Pack")
    assertThat(reconciled.single().isLlmLabeled).isTrue()
    assertThat(reconciled.single().enrichmentAttempted).isTrue()
  }

  @Test
  fun getIndexStats_readsProjectedMetadataAndActiveInsights(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "active.txt").writeText("Active contract renewal due 2027-08-01.")
    File(docsDir, "archive.bin").writeText("binary")
    indexer.sync(nowEpochMillis = 1_000L)

    val activeId = DocumentId("Documents/active.txt")
    val activeInsight = Insight.Deadline(
      id = dev.bongballe.libs.model.InsightId("ins-active"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      documentIds = listOf(activeId),
      createdAtEpochMillis = 1_000L,
      title = "Renewal",
      dueDateIso = "2027-08-01",
      contextSnippet = "Renewal due",
    )
    val dismissedInsight = activeInsight.copy(
      id = dev.bongballe.libs.model.InsightId("ins-dismissed"),
      status = dev.bongballe.libs.model.InsightStatus.DISMISSED,
    )
    store.replaceInsights(listOf(activeInsight, dismissedInsight))

    val stats = store.getIndexStats()
    assertThat(stats.totalDocumentCount).isEqualTo(2)
    assertThat(stats.indexedDocumentCount).isEqualTo(1)
    assertThat(stats.metadataOnlyCount).isEqualTo(1)
    assertThat(stats.activeInsightCount).isEqualTo(1)
    assertThat(stats.totalChunkCount).isAtLeast(1L)
  }

  @Test
  fun wipeIndex_cancelsInFlightSyncAndLeavesIndexEmpty(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "first.txt").writeText("First document contents.")
    File(docsDir, "second.txt").writeText("Second document contents.")

    val secondStarted = CompletableDeferred<Unit>()
    val neverCompletingGate = CompletableDeferred<Unit>()
    var blockSecond = true
    var firstPersistedName: String? = null
    val blockingExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 1

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> {
        if (blockSecond && firstPersistedName != null && file.name != firstPersistedName) {
          secondStarted.complete(Unit)
          neverCompletingGate.await()
        }
        if (firstPersistedName == null) {
          firstPersistedName = file.name
        }
        return listOf(dev.bongballe.libs.model.DocumentPage(1, file.readText()))
      }
    }
    val customIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = blockingExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Default,
    )

    withTimeout(5_000L) {
      supervisorScope {
        val syncJob = async { customIndexer.sync(nowEpochMillis = 1_000L) }
        secondStarted.await()
        val persisted = checkNotNull(firstPersistedName)
        assertThat(store.getDocument(DocumentId("Documents/$persisted"))).isNotNull()

        customIndexer.markPendingResync(dev.bongballe.libs.model.IndexSyncMode.FULL)
        customIndexer.wipeIndex()

        val thrown = try {
          syncJob.await()
          null
        } catch (ce: CancellationException) {
          ce
        }
        assertThat(thrown).isInstanceOf(CancellationException::class.java)
        assertThat(store.getAllDocuments()).isEmpty()
        assertThat(store.readFingerprint()).isNull()
        assertThat(store.getAllInsights()).isEmpty()
        assertThat(store.getAllDossiers()).isEmpty()
        assertThat(customIndexer.progress.value).isEqualTo(dev.bongballe.libs.model.IndexProgress.Idle)

        // Confirm syncing works cleanly after a wipe cancelled the previous run.
        blockSecond = false
        customIndexer.sync(nowEpochMillis = 2_000L)
        assertThat(store.getAllDocuments()).hasSize(2)
      }
    }
  }

  @Test
  fun concurrentSync_serializesWithoutHoldingMutexAndRespectsCancellation(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "single.txt").writeText("Single document contents.")

    val sync1Started = CompletableDeferred<Unit>()
    val sync1Gate = CompletableDeferred<Unit>()
    val activeCalls = java.util.concurrent.atomic.AtomicInteger(0)
    val maxConcurrent = java.util.concurrent.atomic.AtomicInteger(0)
    var extractCalls = 0
    val gatedExtractor = object : dev.bongballe.libs.extract.DocumentExtractor {
      override suspend fun pageCount(file: File, type: dev.bongballe.libs.model.DocumentType): Int = 1

      override suspend fun extractPages(
        file: File,
        type: dev.bongballe.libs.model.DocumentType,
        pageRange: IntRange?,
        ocrEnabled: Boolean,
      ): List<dev.bongballe.libs.model.DocumentPage> {
        val current = activeCalls.incrementAndGet()
        maxConcurrent.updateAndGet { maxOf(it, current) }
        try {
          extractCalls++
          if (extractCalls == 1) {
            sync1Started.complete(Unit)
            sync1Gate.await()
          }
          return listOf(dev.bongballe.libs.model.DocumentPage(1, file.readText()))
        } finally {
          activeCalls.decrementAndGet()
        }
      }
    }
    val customIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = gatedExtractor,
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Default,
    )

    withTimeout(5_000L) {
      supervisorScope {
        val sync1 = async { customIndexer.sync(nowEpochMillis = 1_000L) }
        sync1Started.await()

        val sync2 =
          async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { customIndexer.sync(nowEpochMillis = 2_000L) }
        assertThat(extractCalls).isEqualTo(1)
        assertThat(sync2.isActive).isTrue()

        sync2.cancel()
        val sync2Cancelled = try {
          sync2.await()
          null
        } catch (ce: CancellationException) {
          ce
        }
        assertThat(sync2Cancelled).isInstanceOf(CancellationException::class.java)
        assertThat(sync1.isActive).isTrue()

        sync1Gate.complete(Unit)
        sync1.await()
        assertThat(maxConcurrent.get()).isEqualTo(1)
        assertThat(store.getDocument(DocumentId("Documents/single.txt"))).isNotNull()
      }
    }
  }

  @Test
  fun dossierVersion_refreshesDossiersWithoutReindexingAndOmitsOpaqueEmbeddingTitles(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "apartment_lease.txt").writeText("Apartment lease monthly rent renewal agreement.")
    File(docsDir, "IMG-20260101-WA0014.txt").writeText("Dentist clinic appointment receipt details.")

    val capturedTitles = mutableMapOf<String, String?>()
    val recordingEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) =
        dev.bongballe.data.embedding.EmbedderResolution.Ready(
          dev.bongballe.data.embedding.EmbedderDescriptor("rec_v1", 256),
        )

      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray {
        val key = if ("Apartment" in text) "lease" else "opaque"
        capturedTitles[key] = title
        return FloatArray(256).apply { this[if (key == "lease") 0 else 1] = 1f }
      }
    }

    val customIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = recordingEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    // First sync indexes both files and persists dossierVersion = CURRENT_DOSSIER_VERSION.
    val initial = customIndexer.sync(nowEpochMillis = 1_000L)
    assertThat(initial.indexedCount).isEqualTo(2)
    assertThat(capturedTitles["lease"]).isEqualTo("apartment_lease.txt")
    assertThat(capturedTitles["opaque"]).isNull()
    assertThat(store.readFingerprint()?.dossierVersion).isEqualTo(DefaultDocumentIndexer.CURRENT_DOSSIER_VERSION)

    // Legacy JSON without dossierVersion decodes with default dossierVersion = 1.
    val legacyJson =
      "{\"indexVersion\":${DefaultDocumentIndexer.CURRENT_INDEX_VERSION}," +
        "\"embedderSignature\":\"rec_v1\",\"embeddingDimension\":256}"
    val decodedLegacy = kotlinx.serialization.json.Json.decodeFromString<dev.bongballe.libs.model.IndexFingerprint>(
      legacyJson,
    )
    assertThat(decodedLegacy.dossierVersion).isEqualTo(1)

    // Simulate upgrading from dossierVersion = 1 with a stale generic auto-dossier persisted.
    store.writeFingerprint(decodedLegacy)
    store.replaceDossiers(
      listOf(
        Dossier(
          id = "stale-generic",
          name = "Photos and Notes",
          documentIds = listOf(DocumentId("Documents/IMG-20260101-WA0014.txt")),
          isLlmLabeled = true,
        ),
      ),
    )
    capturedTitles.clear()
    val refreshed = customIndexer.sync(nowEpochMillis = 2_000L)
    assertThat(refreshed.indexedCount).isEqualTo(0)
    assertThat(refreshed.skippedCount).isEqualTo(2)
    assertThat(capturedTitles).isEmpty()
    assertThat(store.readFingerprint()?.dossierVersion).isEqualTo(DefaultDocumentIndexer.CURRENT_DOSSIER_VERSION)
    assertThat(store.getAllDossiers()).isEmpty()
  }

  @Test
  fun insightVersion_refreshesInsightsWithoutReindexingDocuments(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val copyDir = File(storageRoot, "Download").apply { mkdirs() }
    val content = "Exact duplicate contract text for insight refresh test."
    File(docsDir, "contract.txt").writeText(content)
    File(copyDir, "contract.txt").writeText(content)

    val initial = indexer.sync(nowEpochMillis = 1_000L)
    assertThat(initial.indexedCount).isEqualTo(2)
    val initialFingerprint = checkNotNull(store.readFingerprint())
    assertThat(initialFingerprint.insightVersion).isEqualTo(DefaultDocumentIndexer.CURRENT_INSIGHT_VERSION)

    val legacyJson =
      "{\"indexVersion\":${initialFingerprint.indexVersion}," +
        "\"embedderSignature\":\"${initialFingerprint.embedderSignature}\"," +
        "\"embeddingDimension\":${initialFingerprint.embeddingDimension}," +
        "\"dossierVersion\":${initialFingerprint.dossierVersion}}"
    val decodedLegacy = kotlinx.serialization.json.Json.decodeFromString<dev.bongballe.libs.model.IndexFingerprint>(
      legacyJson,
    )
    assertThat(decodedLegacy.insightVersion).isEqualTo(1)

    store.writeFingerprint(decodedLegacy)
    store.replaceInsights(emptyList())
    assertThat(store.getAllInsights()).isEmpty()

    val refreshed = indexer.sync(nowEpochMillis = 2_000L)
    assertThat(refreshed.indexedCount).isEqualTo(0)
    assertThat(refreshed.skippedCount).isEqualTo(2)
    assertThat(store.readFingerprint()?.insightVersion).isEqualTo(DefaultDocumentIndexer.CURRENT_INSIGHT_VERSION)
    assertThat(store.getAllInsights().filterIsInstance<Insight.Duplicate>()).hasSize(1)
  }

  @Test
  fun noOpSync_prunesExpiredDeadlinesWithoutReindexing(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val docFile = File(docsDir, "electric.txt").apply {
      writeText(
        "PACIFIC POWER & LIGHT\n" +
          "Amount Due: \$84.20\n" +
          "Payment due 2027-01-15.\n" +
          "Old payment due 2025-01-10.",
      )
    }
    val day2026 = java.time.LocalDate.of(2026, 12, 30)
      .atStartOfDay(java.time.ZoneOffset.UTC)
      .toInstant()
      .toEpochMilli()
    val embedCalls = java.util.concurrent.atomic.AtomicInteger(0)
    val countingEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) =
        dev.bongballe.data.embedding.EmbedderResolution.Ready(
          dev.bongballe.data.embedding.EmbedderDescriptor("cnt_v1", 256),
        )

      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray {
        embedCalls.incrementAndGet()
        return FloatArray(256).apply { this[0] = 1f }
      }
    }
    val utcIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = countingEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(
        localeProvider = { java.util.Locale.US },
        zoneIdProvider = { java.time.ZoneOffset.UTC },
      ),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
      zoneIdProvider = { java.time.ZoneOffset.UTC },
    )

    utcIndexer.sync(nowEpochMillis = day2026)
    val initialDeadlines = store.getAllInsights().filterIsInstance<Insight.Deadline>()
    assertThat(initialDeadlines).hasSize(1)
    assertThat(initialDeadlines.single().dueDateIso).isEqualTo("2027-01-15")
    assertThat(initialDeadlines.single().title).isEqualTo("Pacific Power & Light · Payment due")

    // No-op sync on a later date prunes expired deadlines without touching embeddings or files.
    embedCalls.set(0)
    val dayAfterDue = java.time.LocalDate.of(2027, 1, 16)
      .atStartOfDay(java.time.ZoneOffset.UTC)
      .toInstant()
      .toEpochMilli()
    val noOpResult = utcIndexer.sync(nowEpochMillis = dayAfterDue)
    assertThat(noOpResult.indexedCount).isEqualTo(0)
    assertThat(embedCalls.get()).isEqualTo(0)
    assertThat(store.getAllInsights().filterIsInstance<Insight.Deadline>()).isEmpty()
    assertThat(docFile.exists()).isTrue()
  }

  @Test
  fun lazyInit_doesNotOpenDatabaseUntilFirstAccessAndGetIndexedMetadataReturnsPersistedMetadata(): Unit = runBlocking {
    val lazyDir = tempFolder.newFolder("lazy_objectbox_db")
    val lazyStore = ObjectBoxIndexStore(lazyDir, Dispatchers.Unconfined)
    try {
      // Constructing ObjectBoxIndexStore must not create ObjectBox database files on disk.
      assertThat(lazyDir.listFiles().orEmpty()).isEmpty()

      val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
      File(docsDir, "lazy.txt").writeText("Lazy store verification text.")
      val lazyIndexer = DefaultDocumentIndexer(
        fileStorage = fileStorage,
        extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
        chunker = TextChunker(),
        embedder = DeterministicHashEmbedder(),
        store = lazyStore,
        deadlineExtractor = DeadlineExtractor(),
        duplicateDetector = DuplicateDetector(),
        dossierClusterer = EmbeddingDossierClusterer(),
        ioContext = Dispatchers.Unconfined,
      )
      lazyIndexer.sync(nowEpochMillis = 1_000L)

      assertThat(lazyDir.listFiles().orEmpty()).isNotEmpty()
      val metadata = lazyIndexer.getIndexedMetadata()
      assertThat(metadata.map { it.id.relativePath }).containsExactly("Documents/lazy.txt")
    } finally {
      lazyStore.close()
    }
  }

  @Test
  fun documentCatalog_fetchesMetadataByIds(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "older.txt").writeText("Older notes.")
    File(docsDir, "newer.txt").writeText("Newer notes.")
    indexer.sync(nowEpochMillis = 1_000L)

    val olderId = DocumentId("Documents/older.txt")
    val catalogRepo = DefaultDocumentCatalogRepository(store = store, ioContext = Dispatchers.Unconfined)
    val byIds = catalogRepo.getMetadataByIds(setOf(olderId, DocumentId("Documents/missing.txt")))
    assertThat(byIds.keys).containsExactly(olderId)
  }

  @Test
  fun dismissedDuplicate_excludedFromInsightRepositoryAndStorageSavings(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val dlDir = File(storageRoot, "Download").apply { mkdirs() }
    val payload = "Identical insurance renewal policy text for duplicate detection."
    File(docsDir, "policy.txt").writeText(payload)
    File(dlDir, "policy_copy.txt").writeText(payload)
    indexer.sync(nowEpochMillis = 1_000L)

    val dupId = insightRepo.observeInsights().first().filterIsInstance<Insight.Duplicate>().single().id
    insightRepo.updateStatus(dupId, dev.bongballe.libs.model.InsightStatus.DISMISSED)
    assertThat(insightRepo.observeInsights().first().filterIsInstance<Insight.Duplicate>()).isEmpty()
    assertThat(insightRepo.observeInsights().first().filterIsInstance<Insight.StorageSavings>()).isEmpty()

    // Re-sync preserves DISMISSED status and omits dismissed duplicate from StorageSavings.
    store.clearIndexForReindex()
    indexer.sync(nowEpochMillis = 2_000L)
    val afterSync = store.getAllInsights()
    val dupInsight = afterSync.filterIsInstance<Insight.Duplicate>().single()
    assertThat(dupInsight.status).isEqualTo(dev.bongballe.libs.model.InsightStatus.DISMISSED)
    assertThat(afterSync.filterIsInstance<Insight.StorageSavings>()).isEmpty()
  }

  @Test
  fun cleanupRepository_findLargeAndStaleFilesFiltersSizeAgeAndTrash(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val now = 200L * 24L * 60L * 60L * 1_000L
    val staleTime = 10L * 24L * 60L * 60L * 1_000L
    val freshTime = now - 5L * 24L * 60L * 60L * 1_000L
    val hugeOld = File(docsDir, "huge_old.bin").apply {
      writeBytes(ByteArray(1_024))
      setLastModified(staleTime)
    }
    File(docsDir, "huge_fresh.bin").apply {
      writeBytes(ByteArray(2_048))
      setLastModified(freshTime)
    }
    File(docsDir, "small_old.bin").apply {
      writeBytes(ByteArray(128))
      setLastModified(staleTime)
    }
    indexer.sync(nowEpochMillis = now)

    val cleanupRepo = DefaultCleanupRepository(store = store, ioContext = Dispatchers.Unconfined)
    val found = cleanupRepo.findLargeAndStaleFiles(
      nowEpochMillis = now,
      minSizeBytes = 512L,
      staleDurationMillis = 90L * 24L * 60L * 60L * 1_000L,
    )
    assertThat(found.map { it.id.relativePath }).containsExactly("Documents/${hugeOld.name}")
  }

  @Test
  fun manualDossierEditsAndExclusions_surviveResync(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val a = File(docsDir, "tax_w2_2026.txt").apply { writeText("Annual tax form W-2 wage statement") }
    val b = File(docsDir, "tax_1099_2026.txt").apply { writeText("Annual tax form 1099 dividend statement") }
    val c = File(docsDir, "tax_receipt_2026.txt").apply { writeText("Annual tax form receipt summary") }
    val cohesiveEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) =
        dev.bongballe.data.embedding.EmbedderResolution.Ready(
          dev.bongballe.data.embedding.EmbedderDescriptor("tax_v1", 256),
        )
      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray = FloatArray(256).apply { this[0] = 1f }
    }
    val taxIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = cohesiveEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    taxIndexer.sync(nowEpochMillis = 1_000L)

    val initial = store.getAllDossiers().first()
    val aId = DocumentId("Documents/${a.name}")
    val bId = DocumentId("Documents/${b.name}")
    val cId = DocumentId("Documents/${c.name}")
    val targetDossier = initial.id

    dossierRepo.removeDocumentFromDossier(targetDossier, cId)
    val afterRemove = store.getAllDossiers().first { it.id == targetDossier }
    assertThat(afterRemove.isUserEdited).isTrue()
    assertThat(afterRemove.excludedDocumentIds).contains(cId)

    // Re-sync must NOT re-add excluded document cId to the user-edited dossier.
    store.clearIndexForReindex()
    taxIndexer.sync(nowEpochMillis = 2_000L)
    val afterResync = store.getAllDossiers().first { it.id == targetDossier }
    assertThat(afterResync.isUserEdited).isTrue()
    assertThat(afterResync.documentIds).containsNoneOf(cId, DocumentId("Documents/missing.txt"))
    assertThat(afterResync.documentIds).containsAtLeast(aId, bId)

    // Explicitly re-adding cId clears its exclusion and persists.
    dossierRepo.addDocumentToDossier(targetDossier, cId)
    val afterReadd = store.getAllDossiers().first { it.id == targetDossier }
    assertThat(afterReadd.documentIds).contains(cId)
    assertThat(afterReadd.excludedDocumentIds).doesNotContain(cId)
  }

  @Test
  fun sync_resumesWhenStoredFingerprintIsIncomplete(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "a.txt").writeText("Duplicate contract text for incomplete resume.")
    File(docsDir, "b.txt").writeText("Duplicate contract text for incomplete resume.")
    val first = indexer.sync(nowEpochMillis = 1_000L)
    val completeFp = checkNotNull(store.readFingerprint())
    assertThat(completeFp.isComplete).isTrue()
    assertThat(first.indexedCount).isEqualTo(2)

    // Simulate crash mid-reindex: fingerprint marked incomplete and insights wiped.
    store.writeFingerprint(completeFp.copy(isComplete = false))
    store.replaceInsights(emptyList())

    val resumed = indexer.sync(nowEpochMillis = 2_000L)
    assertThat(resumed.indexedCount).isEqualTo(0)
    assertThat(store.readFingerprint()?.isComplete).isTrue()
    assertThat(store.getAllInsights().filterIsInstance<Insight.Duplicate>()).hasSize(1)
  }

  @Test
  fun sync_reopensDismissedOrDoneStorageSavingsWhenNewSavingsArrive(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val dlDir = File(storageRoot, "Download").apply { mkdirs() }
    val payload1 = "First duplicate payload bytes for savings reopen."
    File(docsDir, "first.txt").writeText(payload1)
    File(dlDir, "first_copy.txt").writeText(payload1)
    indexer.sync(nowEpochMillis = 1_000L)

    val savingsId = dev.bongballe.libs.model.InsightId("savings:global")
    insightRepo.updateStatus(savingsId, dev.bongballe.libs.model.InsightStatus.DISMISSED)
    assertThat(store.getAllInsights().first { it.id == savingsId }.status)
      .isEqualTo(dev.bongballe.libs.model.InsightStatus.DISMISSED)

    val payload2 = "Second duplicate payload bytes that increase reclaimable storage."
    File(docsDir, "second.txt").writeText(payload2)
    File(dlDir, "second_copy.txt").writeText(payload2)
    indexer.sync(nowEpochMillis = 2_000L)

    val reopened = store.getAllInsights().first { it.id == savingsId } as Insight.StorageSavings
    assertThat(reopened.status).isEqualTo(dev.bongballe.libs.model.InsightStatus.NEW)
    assertThat(reopened.duplicateGroupCount).isEqualTo(2)

    insightRepo.updateStatus(savingsId, dev.bongballe.libs.model.InsightStatus.DONE)
    val payload3 = "Third duplicate payload bytes after done."
    File(docsDir, "third.txt").writeText(payload3)
    File(dlDir, "third_copy.txt").writeText(payload3)
    indexer.sync(nowEpochMillis = 3_000L)

    val reopenedAfterDone = store.getAllInsights().first { it.id == savingsId } as Insight.StorageSavings
    assertThat(reopenedAfterDone.status).isEqualTo(dev.bongballe.libs.model.InsightStatus.NEW)
    assertThat(reopenedAfterDone.duplicateGroupCount).isEqualTo(3)
  }

  @Test
  fun updateInsightStatus_recomputesStorageSavingsAtomicallyWithActiveDuplicatesAndStaleFiles(): Unit = runBlocking {
    val a1 = DocumentId("Documents/a1.pdf")
    val a2 = DocumentId("Download/a2.pdf")
    val b1 = DocumentId("Documents/b1.pdf")
    val b2 = DocumentId("Download/b2.pdf")
    val staleId = DocumentId("Download/old_video.mp4")

    fun member(id: DocumentId, size: Long) = dev.bongballe.libs.model.DocumentMetadata(
      id = id,
      displayName = id.relativePath.substringAfterLast('/'),
      type = dev.bongballe.libs.model.DocumentType.PDF,
      sizeBytes = size,
      lastModifiedEpochMillis = 1_000L,
      extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
    )

    val dupA = Insight.Duplicate(
      id = dev.bongballe.libs.model.InsightId("dup:a"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      createdAtEpochMillis = 1_000L,
      group = dev.bongballe.libs.model.DuplicateGroup(
        kind = dev.bongballe.libs.model.DuplicateKind.EXACT,
        suggestedKeepId = a1,
        members = listOf(member(a1, 100L), member(a2, 100L)),
      ),
    )
    val dupB = Insight.Duplicate(
      id = dev.bongballe.libs.model.InsightId("dup:b"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      createdAtEpochMillis = 1_000L,
      group = dev.bongballe.libs.model.DuplicateGroup(
        kind = dev.bongballe.libs.model.DuplicateKind.EXACT,
        suggestedKeepId = b1,
        members = listOf(member(b1, 250L), member(b2, 250L)),
      ),
    )
    val savings = Insight.StorageSavings(
      id = dev.bongballe.libs.model.InsightId("savings:global"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      documentIds = listOf(a1, a2, b1, b2, staleId),
      createdAtEpochMillis = 1_000L,
      reclaimableBytes = 350L,
      duplicateGroupCount = 2,
      staleFileCount = 1,
    )
    store.replaceInsights(listOf(dupA, dupB, savings))

    store.updateInsightStatus(dupA.id, dev.bongballe.libs.model.InsightStatus.DISMISSED)
    val afterFirst = store.getAllInsights().filterIsInstance<Insight.StorageSavings>().single()
    assertThat(afterFirst.reclaimableBytes).isEqualTo(250L)
    assertThat(afterFirst.duplicateGroupCount).isEqualTo(1)
    assertThat(afterFirst.staleFileCount).isEqualTo(1)
    assertThat(afterFirst.documentIds).containsExactly(b1, b2, staleId)

    store.updateInsightStatus(dupB.id, dev.bongballe.libs.model.InsightStatus.DONE)
    val afterSecond = store.getAllInsights().filterIsInstance<Insight.StorageSavings>().single()
    assertThat(afterSecond.reclaimableBytes).isEqualTo(0L)
    assertThat(afterSecond.duplicateGroupCount).isEqualTo(0)
    assertThat(afterSecond.staleFileCount).isEqualTo(1)
    assertThat(afterSecond.documentIds).containsExactly(staleId)
  }

  @Test
  fun updateInsightStatus_resynthesizesStorageSavingsWhenUndoingSoleDuplicate(): Unit = runBlocking {
    val keepId = DocumentId("Documents/lease.pdf")
    val copyId = DocumentId("Download/lease_copy.pdf")

    fun member(id: DocumentId, size: Long) = dev.bongballe.libs.model.DocumentMetadata(
      id = id,
      displayName = id.relativePath.substringAfterLast('/'),
      type = dev.bongballe.libs.model.DocumentType.PDF,
      sizeBytes = size,
      lastModifiedEpochMillis = 1_000L,
      extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
    )

    val soleDup = Insight.Duplicate(
      id = dev.bongballe.libs.model.InsightId("dup:sole"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      createdAtEpochMillis = 2_000L,
      group = dev.bongballe.libs.model.DuplicateGroup(
        kind = dev.bongballe.libs.model.DuplicateKind.EXACT,
        suggestedKeepId = keepId,
        members = listOf(member(keepId, 500L), member(copyId, 500L)),
      ),
    )
    val savings = Insight.StorageSavings(
      id = dev.bongballe.libs.model.InsightId("savings:global"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      documentIds = listOf(keepId, copyId),
      createdAtEpochMillis = 1_000L,
      reclaimableBytes = 500L,
      duplicateGroupCount = 1,
      staleFileCount = 0,
    )
    store.replaceInsights(listOf(soleDup, savings))

    store.updateInsightStatus(soleDup.id, dev.bongballe.libs.model.InsightStatus.DONE)
    assertThat(store.getAllInsights().filterIsInstance<Insight.StorageSavings>()).isEmpty()

    store.updateInsightStatus(soleDup.id, dev.bongballe.libs.model.InsightStatus.SEEN)
    val restored = store.getAllInsights().filterIsInstance<Insight.StorageSavings>().single()
    assertThat(restored.reclaimableBytes).isEqualTo(500L)
    assertThat(restored.duplicateGroupCount).isEqualTo(1)
    assertThat(restored.staleFileCount).isEqualTo(0)
    assertThat(restored.documentIds).containsExactly(keepId, copyId)
  }

  @Test
  fun sync_reportsIsInitialIndexOnlyOnFirstRunAndAfterWipe(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "lease.txt").writeText("Apartment lease expires on 2027-06-30.")

    val initial = indexer.sync(nowEpochMillis = 1_000L)
    assertThat(initial.isInitialIndex).isTrue()
    assertThat(initial.indexedCount).isEqualTo(1)

    val noOp = indexer.sync(nowEpochMillis = 2_000L)
    assertThat(noOp.isInitialIndex).isFalse()
    assertThat(noOp.indexedCount).isEqualTo(0)

    File(docsDir, "receipt.txt").writeText("Grocery store receipt total 54.10.")
    val incremental = indexer.sync(nowEpochMillis = 3_000L)
    assertThat(incremental.isInitialIndex).isFalse()
    assertThat(incremental.indexedCount).isEqualTo(1)

    indexer.wipeIndex()
    val afterWipe = indexer.sync(nowEpochMillis = 4_000L)
    assertThat(afterWipe.isInitialIndex).isTrue()
    assertThat(afterWipe.indexedCount).isEqualTo(2)
  }

  @Test
  fun markInsightsSeen_transitionsOnlyNewInsightsAtomically(): Unit = runBlocking {
    val docId = DocumentId("Documents/lease.pdf")
    val newDeadline = Insight.Deadline(
      id = dev.bongballe.libs.model.InsightId("dl:new"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      documentIds = listOf(docId),
      createdAtEpochMillis = 1_000L,
      title = "New",
      dueDateIso = "2027-06-30",
      contextSnippet = "Due",
    )
    val doneDeadline = newDeadline.copy(
      id = dev.bongballe.libs.model.InsightId("dl:done"),
      status = dev.bongballe.libs.model.InsightStatus.DONE,
    )
    val dismissedDeadline = newDeadline.copy(
      id = dev.bongballe.libs.model.InsightId("dl:dismissed"),
      status = dev.bongballe.libs.model.InsightStatus.DISMISSED,
    )
    store.replaceInsights(listOf(newDeadline, doneDeadline, dismissedDeadline))

    insightRepo.markInsightsSeen(listOf(newDeadline.id, doneDeadline.id, dismissedDeadline.id))

    val byId = store.getAllInsights().associateBy { it.id }
    assertThat(byId.getValue(newDeadline.id).status).isEqualTo(dev.bongballe.libs.model.InsightStatus.SEEN)
    assertThat(byId.getValue(doneDeadline.id).status).isEqualTo(dev.bongballe.libs.model.InsightStatus.DONE)
    assertThat(byId.getValue(dismissedDeadline.id).status).isEqualTo(dev.bongballe.libs.model.InsightStatus.DISMISSED)
  }

  @Test
  fun sync_marksIncompleteBeforeDeletionAndSha256BackfillSoNextSyncReconciles(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val leaseFile = File(docsDir, "lease.txt").apply {
      writeText("Apartment lease expires on 2027-06-30.")
    }
    indexer.sync(nowEpochMillis = 1_000L)
    assertThat(store.readFingerprint()?.isComplete).isTrue()
    assertThat(store.getAllInsights().filterIsInstance<Insight.Deadline>()).isNotEmpty()

    // Pure deletion interrupted right after removeDocuments must leave isComplete = false.
    leaseFile.delete()
    var failAfterRemove = true
    val interruptingRemoveStore = object : IndexStore by store {
      override fun removeDocuments(ids: Collection<DocumentId>) {
        store.removeDocuments(ids)
        if (failAfterRemove) {
          failAfterRemove = false
          throw CancellationException("Simulated worker preemption after deletion")
        }
      }
    }
    val interruptingRemoveIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = interruptingRemoveStore,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    var caughtRemovalCancel = false
    try {
      interruptingRemoveIndexer.sync(nowEpochMillis = 2_000L)
    } catch (_: CancellationException) {
      caughtRemovalCancel = true
    }
    assertThat(caughtRemovalCancel).isTrue()
    assertThat(store.readFingerprint()?.isComplete).isFalse()

    indexer.sync(nowEpochMillis = 3_000L)
    assertThat(store.readFingerprint()?.isComplete).isTrue()
    assertThat(store.getAllInsights().filterIsInstance<Insight.Deadline>()).isEmpty()

    // SHA-256 backfill interrupted right after batch write must also leave isComplete = false.
    val dlDir = File(storageRoot, "Download").apply { mkdirs() }
    val content = "Exact duplicate contract body for backfill recovery test."
    val docA = File(docsDir, "contract_a.txt").apply { writeText(content) }
    val docB = File(dlDir, "contract_b.txt").apply { writeText(content) }
    indexer.sync(nowEpochMillis = 4_000L)
    // Simulate pre-existing indexed rows lacking sha256 digests so backfillCollidingSha256 runs.
    val metaA = store.getDocument(DocumentId("Documents/contract_a.txt"))!!
    val metaB = store.getDocument(DocumentId("Download/contract_b.txt"))!!
    store.upsertDocument(
      IndexedDocument(metaA.metadata.copy(sha256 = null), metaA.documentVector, metaA.extractedNumbers),
      emptyList(),
    )
    store.upsertDocument(
      IndexedDocument(metaB.metadata.copy(sha256 = null), metaB.documentVector, metaB.extractedNumbers),
      emptyList(),
    )
    store.replaceInsights(emptyList())
    assertThat(store.readFingerprint()?.isComplete).isTrue()

    var failAfterBackfill = true
    val interruptingBackfillStore = object : IndexStore by store {
      override fun updateDocumentSha256Batch(updates: Map<DocumentId, String>) {
        store.updateDocumentSha256Batch(updates)
        if (failAfterBackfill) {
          failAfterBackfill = false
          throw CancellationException("Simulated worker preemption after SHA-256 backfill")
        }
      }
    }
    val interruptingBackfillIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = interruptingBackfillStore,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    var caughtBackfillCancel = false
    try {
      interruptingBackfillIndexer.sync(nowEpochMillis = 5_000L)
    } catch (_: CancellationException) {
      caughtBackfillCancel = true
    }
    assertThat(caughtBackfillCancel).isTrue()
    assertThat(docA.isFile && docB.isFile).isTrue()
    assertThat(store.readFingerprint()?.isComplete).isFalse()

    indexer.sync(nowEpochMillis = 6_000L)
    assertThat(store.readFingerprint()?.isComplete).isTrue()
    assertThat(store.getAllInsights().filterIsInstance<Insight.Duplicate>()).isNotEmpty()
  }

  @Test
  fun sync_preservesExistingIndexWhenScanThrowsAccessDeniedOnVersionBump(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "important.txt").writeText("Important contract preserved across unreadable scan.")
    indexer.sync(nowEpochMillis = 1_000L)
    assertThat(store.getAllDocumentMetadata()).hasSize(1)

    store.writeFingerprint(
      IndexFingerprint(
        indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION - 1,
        isComplete = true,
      ),
    )

    val failingStorage = object : FileStorageRepository by fileStorage {
      override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> =
        throw java.nio.file.AccessDeniedException("/storage/emulated/0")
    }
    val failingIndexer = DefaultDocumentIndexer(
      fileStorage = failingStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = DeterministicHashEmbedder(),
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    var caught = false
    try {
      failingIndexer.sync(nowEpochMillis = 2_000L)
    } catch (_: java.nio.file.AccessDeniedException) {
      caught = true
    }

    assertThat(caught).isTrue()
    assertThat(store.getAllDocumentMetadata().map { it.id.relativePath })
      .containsExactly("Documents/important.txt")
  }

  @Test
  fun sync_preservesNewAndReplacesModifiedDeadlinesAcrossMidLoopQuotaInterruption(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val existingFile = File(docsDir, "a_existing_deadline.txt").apply {
      writeText("Lease agreement. Payment due 2027-06-15.")
      setLastModified(1_000L)
    }
    val unchangedFile = File(docsDir, "b_unchanged_deadline.txt").apply {
      writeText("Renewal notice. Due date 2027-09-01.")
      setLastModified(1_000L)
    }
    val baseNow = java.time.Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()
    indexer.sync(nowEpochMillis = baseNow)

    val existingDeadline = store.getAllInsights()
      .filterIsInstance<Insight.Deadline>()
      .first { it.documentIds == listOf(DocumentId("Documents/a_existing_deadline.txt")) }
    val unchangedDeadline = store.getAllInsights()
      .filterIsInstance<Insight.Deadline>()
      .first { it.documentIds == listOf(DocumentId("Documents/b_unchanged_deadline.txt")) }
    assertThat(existingDeadline.dueDateIso).isEqualTo("2027-06-15")
    assertThat(unchangedDeadline.dueDateIso).isEqualTo("2027-09-01")
    store.updateInsightStatus(unchangedDeadline.id, dev.bongballe.libs.model.InsightStatus.SEEN)
    store.markInsightNotified(unchangedDeadline.id, notifiedAtEpochMillis = 42_000L)

    // Modify existingFile (replacing its deadline), update unchangedFile (keeping its deadline),
    // add a new deadline doc, and add a trailing doc that triggers quota exceeded on first embed.
    existingFile.writeText("Amended lease agreement. Payment due 2027-07-20. Extra clause.")
    existingFile.setLastModified(5_000L)
    unchangedFile.writeText("Updated renewal notice text. Due date 2027-09-01. Additional line.")
    unchangedFile.setLastModified(4_000L)
    File(docsDir, "c_new_deadline.txt").apply {
      writeText("Insurance policy invoice. Payment due 2027-08-10.")
      setLastModified(3_000L)
    }
    File(docsDir, "zzz_quota_trigger.txt").apply {
      writeText("QUOTA_TRIGGER document that exhausts AICore quota mid-batch.")
      setLastModified(2_000L)
    }

    var shouldThrowQuota = true
    val baseEmbedder = DeterministicHashEmbedder()
    val flakyEmbedder = object : dev.bongballe.data.embedding.TextEmbedder by baseEmbedder {
      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray {
        if (shouldThrowQuota && "QUOTA_TRIGGER" in text) {
          shouldThrowQuota = false
          throw dev.bongballe.data.embedding.EmbeddingQuotaExceededException(
            "Quota hit",
            retryDelayMillis = 60_000L,
          )
        }
        return baseEmbedder.embed(text, task, title)
      }
    }
    val quotaIndexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = flakyEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )

    var caughtQuota = false
    try {
      quotaIndexer.sync(nowEpochMillis = baseNow + 10_000L)
    } catch (_: dev.bongballe.data.embedding.EmbeddingQuotaExceededException) {
      caughtQuota = true
    }
    assertThat(caughtQuota).isTrue()
    assertThat(store.readFingerprint()?.isComplete).isFalse()
    assertThat(store.getDocument(DocumentId("Documents/a_existing_deadline.txt"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.INDEXED)
    assertThat(store.getDocument(DocumentId("Documents/c_new_deadline.txt"))?.metadata?.extractionStatus)
      .isEqualTo(dev.bongballe.libs.model.ExtractionStatus.INDEXED)

    // Resume sync after quota window; previously indexed docs are skipped from toProcess,
    // so deadlines must already have been persisted atomically with each document upsert.
    quotaIndexer.sync(nowEpochMillis = baseNow + 70_000L)
    assertThat(store.readFingerprint()?.isComplete).isTrue()

    val finalDeadlines = store.getAllInsights().filterIsInstance<Insight.Deadline>()
    assertThat(finalDeadlines.map { it.dueDateIso }).containsExactly("2027-07-20", "2027-08-10", "2027-09-01")
    val preserved = finalDeadlines.first { it.dueDateIso == "2027-09-01" }
    assertThat(preserved.status).isEqualTo(dev.bongballe.libs.model.InsightStatus.SEEN)
    assertThat(preserved.notifiedAtEpochMillis).isEqualTo(42_000L)
  }

  @Test
  fun store_handlesCaseDifferingPathsWithoutCollision() {
    val upperId = DocumentId("Documents/Lease.pdf")
    val lowerId = DocumentId("Documents/lease.pdf")
    val upperMeta = DocumentMetadata(
      id = upperId,
      displayName = "Lease.pdf",
      type = dev.bongballe.libs.model.DocumentType.PDF,
      sizeBytes = 100L,
      lastModifiedEpochMillis = 1_000L,
      extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
    )
    val lowerMeta = upperMeta.copy(id = lowerId, displayName = "lease.pdf", sizeBytes = 200L)
    val upperDeadline = Insight.Deadline(
      id = dev.bongballe.libs.model.InsightId("deadline:${upperId.relativePath}:2027-06-01"),
      status = dev.bongballe.libs.model.InsightStatus.NEW,
      documentIds = listOf(upperId),
      createdAtEpochMillis = 1_000L,
      title = "Upper lease",
      dueDateIso = "2027-06-01",
      contextSnippet = "Upper due",
    )
    val lowerDeadline = upperDeadline.copy(
      id = dev.bongballe.libs.model.InsightId("deadline:${lowerId.relativePath}:2027-06-01"),
      documentIds = listOf(lowerId),
      title = "Lower lease",
      contextSnippet = "Lower due",
    )

    store.upsertDocument(
      document = IndexedDocument(upperMeta, null),
      chunks = listOf(
        IndexedChunk(
          chunk = dev.bongballe.libs.model.DocumentChunk(upperId, 1, 0, "Upper content"),
          vector = null,
        ),
      ),
      deadlines = listOf(upperDeadline),
    )
    store.upsertDocument(
      document = IndexedDocument(lowerMeta, null),
      chunks = listOf(
        IndexedChunk(
          chunk = dev.bongballe.libs.model.DocumentChunk(lowerId, 1, 0, "Lower content"),
          vector = null,
        ),
      ),
      deadlines = listOf(lowerDeadline),
    )

    assertThat(store.getDocument(upperId)?.metadata?.sizeBytes).isEqualTo(100L)
    assertThat(store.getDocument(lowerId)?.metadata?.sizeBytes).isEqualTo(200L)
    assertThat(store.getLeadingChunkTextsForDocuments(setOf(upperId))[upperId]).containsExactly("Upper content")
    assertThat(store.getLeadingChunkTextsForDocuments(setOf(lowerId))[lowerId]).containsExactly("Lower content")
    assertThat(store.getDocumentIdsWithChunks(setOf(upperId, lowerId))).containsExactly(upperId, lowerId)

    store.markInsightsSeen(listOf(upperDeadline.id))
    assertThat(store.getAllInsights().first { it.id == upperDeadline.id }.status)
      .isEqualTo(dev.bongballe.libs.model.InsightStatus.SEEN)
    assertThat(store.getAllInsights().first { it.id == lowerDeadline.id }.status)
      .isEqualTo(dev.bongballe.libs.model.InsightStatus.NEW)

    store.updateInsightStatus(lowerDeadline.id, dev.bongballe.libs.model.InsightStatus.DISMISSED)
    store.markInsightNotified(upperDeadline.id, notifiedAtEpochMillis = 9_999L)
    assertThat(store.getAllInsights().first { it.id == upperDeadline.id }.notifiedAtEpochMillis).isEqualTo(9_999L)
    assertThat(store.getAllInsights().first { it.id == lowerDeadline.id }.status)
      .isEqualTo(dev.bongballe.libs.model.InsightStatus.DISMISSED)
    assertThat(store.getAllInsights().first { it.id == lowerDeadline.id }.notifiedAtEpochMillis).isNull()
  }
}
