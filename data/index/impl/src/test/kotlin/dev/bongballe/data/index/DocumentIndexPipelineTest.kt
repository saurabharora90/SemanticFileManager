package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.DeterministicHashEmbedder
import dev.bongballe.data.files.DefaultFileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.ImageFingerprinter
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.libs.extract.DefaultDocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.Insight
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
}
