package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.ImageFingerprinter
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightStatus
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentIndexPipelineTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private lateinit var storageRoot: File
  private lateinit var trashDir: File
  private lateinit var indexDir: File

  private lateinit var fileStorage: FileStorageRepository
  private lateinit var extractor: DocumentExtractor
  private lateinit var embedder: TextEmbedder
  private lateinit var store: FileIndexStore
  private lateinit var indexer: DefaultDocumentIndexer
  private lateinit var searchRepo: DefaultSearchRepository
  private lateinit var insightRepo: DefaultInsightRepository
  private lateinit var dossierRepo: DefaultDossierRepository
  private lateinit var cleanupRepo: DefaultCleanupRepository

  @Before
  fun setUp() {
    storageRoot = tempFolder.newFolder("storage")
    trashDir = tempFolder.newFolder("trash")
    indexDir = tempFolder.newFolder("index")

    fileStorage = FileStorageRepository.create(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint =
          ImageFingerprint(dHash = 12345L, widthPx = 1080, heightPx = 1920)
      },
      ioContext = Dispatchers.Unconfined,
    )
    extractor = DocumentExtractor.create(ioContext = Dispatchers.Unconfined)
    embedder = TextEmbedder.deterministicHash()
    buildStackWithEmbedder(embedder)
  }

  private fun buildStackWithEmbedder(activeEmbedder: TextEmbedder) {
    store = FileIndexStore(
      directoryProvider = object : IndexDirectoryProvider {
        override val indexDirectory: File = indexDir
      },
    )
    val deadlineExtractor = DeadlineExtractor()
    val duplicateDetector = DuplicateDetector()
    val dossierClusterer = EmbeddingDossierClusterer()

    indexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = extractor,
      chunker = TextChunker(),
      embedder = activeEmbedder,
      store = store,
      deadlineExtractor = deadlineExtractor,
      duplicateDetector = duplicateDetector,
      dossierClusterer = dossierClusterer,
      ioContext = Dispatchers.Unconfined,
    )
    searchRepo = DefaultSearchRepository(store, activeEmbedder, Dispatchers.Unconfined)
    insightRepo = DefaultInsightRepository(store, Dispatchers.Unconfined)
    dossierRepo = DefaultDossierRepository(store, Dispatchers.Unconfined)
    cleanupRepo = DefaultCleanupRepository(store, duplicateDetector, Dispatchers.Unconfined)
  }

  @Test
  fun endToEndSync_indexesSearchesPersistsAndIncrementallySkipsUnchangedFiles(): Unit = runBlocking {
    val leaseFile = writeFile(
      "Documents/apartment-lease.txt",
      "Residential lease agreement. Monthly rent is $2,400. Lease ends December 31, 2027.",
    )
    writeFile(
      "Download/apartment-lease-copy.txt",
      "Residential lease agreement. Monthly rent is $2,400. Lease ends December 31, 2027.",
    )
    writeFile(
      "Download/w2-tax-2026.md",
      "# Tax Return W-2\nFederal tax withholding summary due April 15, 2027.",
    )

    val firstRun = indexer.sync(nowEpochMillis = 10_000L)
    assertThat(firstRun.indexedCount).isEqualTo(3)
    assertThat(firstRun.skippedCount).isEqualTo(0)

    // Hybrid search ranks the lease document first.
    val hits = searchRepo.search("monthly rent lease agreement")
    assertThat(hits).isNotEmpty()
    assertThat(hits.first().documentId.relativePath).contains("apartment-lease")

    // Instant filename search finds tax doc immediately.
    val instant = searchRepo.instantSearch("w2-tax")
    assertThat(instant.map { it.displayName }).containsExactly("w2-tax-2026.md")

    // Exact duplicate detected across Documents and Download.
    val duplicates = cleanupRepo.findDuplicates()
    assertThat(duplicates).hasSize(1)
    assertThat(cleanupRepo.totalReclaimableBytes()).isEqualTo(leaseFile.length())

    // Deadlines generated.
    val insights = insightRepo.observeInsights().first()
    val deadlineDates = insights.filterIsInstance<Insight.Deadline>().map { it.dueDateIso }
    assertThat(deadlineDates).containsAtLeast("2027-12-31", "2027-04-15")

    // Dismiss an insight and persist a user-renamed/pinned dossier, then reopen store from disk.
    val firstDeadline = insights.filterIsInstance<Insight.Deadline>().first()
    insightRepo.updateStatus(firstDeadline.id, InsightStatus.DISMISSED)
    store.replaceDossiers(
      listOf(
        dev.bongballe.libs.model.Dossier(
          id = "dossier:apartment",
          name = "Apartment",
          documentIds = listOf(DocumentId("Documents/apartment-lease.txt")),
        ),
      ),
    )
    dossierRepo.renameDossier("dossier:apartment", "Home Lease")
    dossierRepo.setPinned("dossier:apartment", true)

    // Simulate process restart by creating a fresh FileIndexStore on the same directory.
    buildStackWithEmbedder(embedder)

    val secondRun = indexer.sync(nowEpochMillis = 20_000L)
    assertThat(secondRun.indexedCount).isEqualTo(0)
    assertThat(secondRun.skippedCount).isEqualTo(3)

    // Dismissed status and user-renamed/pinned dossier survive restart + re-sync.
    assertThat(insightRepo.observeInsights(includeDismissed = false).first().map { it.id })
      .doesNotContain(firstDeadline.id)
    val persistedDossiers = dossierRepo.observeDossiers().first()
    assertThat(persistedDossiers.first().name).isEqualTo("Home Lease")
    assertThat(persistedDossiers.first().isPinned).isTrue()

    // Deleting a file removes it on next sync.
    assertThat(leaseFile.delete()).isTrue()
    val thirdRun = indexer.sync(nowEpochMillis = 30_000L)
    assertThat(thirdRun.removedCount).isEqualTo(1)
    assertThat(store.getDocument(DocumentId("Documents/apartment-lease.txt"))).isNull()
  }

  @Test
  fun fingerprintDrift_triggersAutomaticFullReindexAndWipeClearsStore(): Unit = runBlocking {
    writeFile("Documents/policy.txt", "Auto insurance policy renews May 1, 2027.")
    val initial = indexer.sync(nowEpochMillis = 1_000L)
    assertThat(initial.indexedCount).isEqualTo(1)

    // Switch to a different embedding dimension -> fingerprint drift forces full re-index.
    buildStackWithEmbedder(TextEmbedder.deterministicHash(dimension = 128))
    val afterDrift = indexer.sync(nowEpochMillis = 2_000L)
    assertThat(afterDrift.indexedCount).isEqualTo(1)
    assertThat(afterDrift.skippedCount).isEqualTo(0)
    assertThat(store.readFingerprint()?.embeddingDimension).isEqualTo(128)

    indexer.wipeIndex()
    assertThat(store.getAllDocuments()).isEmpty()
    assertThat(store.getAllInsights()).isEmpty()
    assertThat(store.getAllDossiers()).isEmpty()
  }

  private fun writeFile(relativePath: String, content: String): File {
    val file = File(storageRoot, relativePath)
    file.parentFile?.mkdirs()
    file.writeText(content)
    return file
  }
}
