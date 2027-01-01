package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.DeterministicHashEmbedder
import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.SearchSuggestionSource
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SearchDiscoveryRepositoryTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private lateinit var obxDir: File
  private lateinit var store: ObjectBoxIndexStore
  private lateinit var searchRepo: DefaultSearchRepository

  @Before
  fun setUp() {
    obxDir = tempFolder.newFolder("objectbox_search_discovery")
    store = ObjectBoxIndexStore(obxDir, Dispatchers.IO)
    searchRepo = DefaultSearchRepository(store, DeterministicHashEmbedder(), Dispatchers.IO)
  }

  @After
  fun tearDown() {
    store.close()
  }

  @Test
  fun observeSearchDiscovery_emitsLiveUpdatesForDocumentsImagesAndDossiers(): Unit = runBlocking {
    val initial = withTimeout(5_000L) {
      searchRepo.observeSearchDiscovery().first()
    }
    assertThat(initial.totalSearchableCount).isEqualTo(0)
    assertThat(initial.suggestions).isEmpty()

    val pdfId = DocumentId("Documents/lease.pdf")
    val imgId = DocumentId("DCIM/Screenshots/router.jpg")
    val imgIdB = DocumentId("DCIM/Screenshots/modem.jpg")
    store.writeFingerprint(IndexFingerprint(indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION))
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = pdfId,
          displayName = "lease.pdf",
          type = DocumentType.PDF,
          sizeBytes = 2_048L,
          lastModifiedEpochMillis = 2_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(pdfId, pageNumber = 1, chunkIndex = 0, text = "Refundable security deposit terms"),
          vector = null,
        ),
      ),
    )
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = imgId,
          displayName = "router.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 1_024L,
          lastModifiedEpochMillis = 3_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(imgId, pageNumber = 1, chunkIndex = 0, text = "Cedarhome wireless setup"),
          vector = null,
        ),
      ),
    )
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = imgIdB,
          displayName = "modem.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 1_024L,
          lastModifiedEpochMillis = 3_500L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(imgIdB, pageNumber = 1, chunkIndex = 0, text = "Cedarhome guest network"),
          vector = null,
        ),
      ),
    )

    val afterDocs = withTimeout(5_000L) {
      searchRepo.observeSearchDiscovery().first { it.totalSearchableCount == 3 }
    }
    assertThat(afterDocs.searchableDocumentCount).isEqualTo(1)
    assertThat(afterDocs.searchableImageCount).isEqualTo(2)
    assertThat(afterDocs.suggestions.any { it.source == SearchSuggestionSource.OCR_IMAGE }).isTrue()

    store.replaceDossiers(
      listOf(Dossier(id = "d1", name = "Apartment Lease", documentIds = listOf(pdfId), isPinned = true)),
    )
    val afterDossier = withTimeout(5_000L) {
      searchRepo.observeSearchDiscovery().first { snap ->
        snap.suggestions.any { it.query == "Apartment Lease" && it.source == SearchSuggestionSource.COLLECTION }
      }
    }
    assertThat(afterDossier.suggestions.first().query).isEqualTo("Apartment Lease")
  }

  @Test
  fun observeSearchDiscovery_excludesZeroTextPhotosFromCountAndSampling(): Unit = runBlocking {
    val olderOcrA = DocumentId("DCIM/Screenshots/cedar_a.jpg")
    val olderOcrB = DocumentId("DCIM/Screenshots/cedar_b.jpg")
    store.writeFingerprint(IndexFingerprint(indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION))
    for ((id, modified, text) in listOf(
      Triple(olderOcrA, 1_000L, "Cedarhome router"),
      Triple(olderOcrB, 1_500L, "Cedarhome modem"),
    )) {
      store.upsertDocument(
        document = IndexedDocument(
          metadata = DocumentMetadata(
            id = id,
            displayName = id.relativePath.substringAfterLast('/'),
            type = DocumentType.IMAGE,
            sizeBytes = 1_024L,
            lastModifiedEpochMillis = modified,
            extractionStatus = ExtractionStatus.INDEXED,
          ),
          documentVector = null,
        ),
        chunks = listOf(
          IndexedChunk(
            chunk = DocumentChunk(id, pageNumber = 1, chunkIndex = 0, text = text),
            vector = null,
          ),
        ),
      )
    }
    // 25 newer blank photos with ExtractionStatus.INDEXED and zero chunks must not count or starve OCR images.
    for (idx in 1..25) {
      val blankId = DocumentId("DCIM/Camera/IMG_$idx.jpg")
      store.upsertDocument(
        document = IndexedDocument(
          metadata = DocumentMetadata(
            id = blankId,
            displayName = "IMG_$idx.jpg",
            type = DocumentType.IMAGE,
            sizeBytes = 2_048L,
            lastModifiedEpochMillis = 10_000L + idx,
            extractionStatus = ExtractionStatus.INDEXED,
          ),
          documentVector = null,
        ),
        chunks = emptyList(),
      )
    }

    val snapshot = withTimeout(5_000L) {
      searchRepo.observeSearchDiscovery().first()
    }
    assertThat(snapshot.searchableImageCount).isEqualTo(2)
    assertThat(snapshot.suggestions).containsExactly(
      dev.bongballe.libs.model.SearchSuggestion("cedarhome", SearchSuggestionSource.OCR_IMAGE),
    )

    val countsOnly = withTimeout(5_000L) {
      searchRepo.observeSearchDiscovery(maxSuggestions = 0).first()
    }
    assertThat(countsOnly.searchableImageCount).isEqualTo(2)
    assertThat(countsOnly.suggestions).isEmpty()
  }

  @Test
  fun instantSearchAndSearch_scopeResultsToDossierIdAndHandleMissingDossier(): Unit = runBlocking {
    val pdfA = DocumentId("Documents/warranty_espresso.pdf")
    val pdfB = DocumentId("Documents/warranty_car.pdf")
    store.writeFingerprint(IndexFingerprint(indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION))
    for ((id, text) in listOf(
      pdfA to "Limited warranty covers espresso boiler",
      pdfB to "Limited warranty covers car engine",
    )) {
      store.upsertDocument(
        document = IndexedDocument(
          metadata = DocumentMetadata(
            id = id,
            displayName = id.relativePath.substringAfterLast('/'),
            type = DocumentType.PDF,
            sizeBytes = 2_048L,
            lastModifiedEpochMillis = 2_000L,
            extractionStatus = ExtractionStatus.INDEXED,
          ),
          documentVector = null,
        ),
        chunks = listOf(
          IndexedChunk(chunk = DocumentChunk(id, pageNumber = 1, chunkIndex = 0, text = text), vector = null),
        ),
      )
    }
    store.replaceDossiers(
      listOf(Dossier(id = "dos-home", name = "Home Appliances", documentIds = listOf(pdfA))),
    )

    assertThat(searchRepo.instantSearch("warranty", dossierId = "dos-home").map { it.id })
      .containsExactly(pdfA)
    assertThat(searchRepo.instantSearch("warranty", dossierId = "missing")).isEmpty()

    assertThat(searchRepo.search("warranty", dossierId = "dos-home").map { it.documentId })
      .containsExactly(pdfA)
    assertThat(searchRepo.search("warranty", dossierId = "missing")).isEmpty()
  }

  @Test
  fun search_populatesDocumentTypeForPdfAndImageHits(): Unit = runBlocking {
    val pdfId = DocumentId("Documents/espresso-manual.pdf")
    val imgId = DocumentId("Screenshots/espresso-receipt.jpg")
    store.writeFingerprint(IndexFingerprint(indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION))
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = pdfId,
          displayName = "espresso-manual.pdf",
          type = DocumentType.PDF,
          sizeBytes = 4_096L,
          lastModifiedEpochMillis = 1_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(pdfId, pageNumber = 4, chunkIndex = 0, text = "Limited warranty covers boiler"),
          vector = null,
        ),
      ),
    )
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = imgId,
          displayName = "espresso-receipt.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 512L,
          lastModifiedEpochMillis = 2_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(imgId, pageNumber = 1, chunkIndex = 0, text = "Receipt espresso machine warranty"),
          vector = null,
        ),
      ),
    )

    val hits = searchRepo.search("warranty")
    assertThat(hits.map { it.documentId to it.documentType }).containsExactly(
      pdfId to DocumentType.PDF,
      imgId to DocumentType.IMAGE,
    )
  }

  @Test
  fun search_handlesSingleDocIdfFloorCjkHyphenatedCodesAndCenteredSnippets(): Unit = runBlocking {
    val docId = DocumentId("Documents/tax-forms.txt")
    val padding = "routine appendix details ".repeat(35)
    val text = "${padding}Form W-2 and K-1 tax summary 確定申告期限のお知らせ $padding"
    store.writeFingerprint(IndexFingerprint(indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION))
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = docId,
          displayName = "tax-forms.txt",
          type = DocumentType.TEXT,
          sizeBytes = text.length.toLong(),
          lastModifiedEpochMillis = 1_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(docId, pageNumber = 1, chunkIndex = 0, text = text),
          vector = null,
        ),
      ),
    )

    val w2Hits = searchRepo.search("w-2")
    assertThat(w2Hits).hasSize(1)
    assertThat(w2Hits.single().keywordScore).isAtLeast(0.15f)
    assertThat(w2Hits.single().snippet.length).isAtMost(600)
    assertThat(w2Hits.single().snippet).contains("W-2")
    assertThat(w2Hits.single().snippet).startsWith("…")
    assertThat(w2Hits.single().snippet).endsWith("…")

    assertThat(searchRepo.search("k-1").map { it.documentId }).containsExactly(docId)
    assertThat(searchRepo.search("確定申告").map { it.documentId }).containsExactly(docId)

    val reportId = DocumentId("Downloads/report-1.pdf")
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = reportId,
          displayName = "report-1.pdf",
          type = DocumentType.PDF,
          sizeBytes = 64L,
          lastModifiedEpochMillis = 2_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(reportId, pageNumber = 1, chunkIndex = 0, text = "Quarterly summary report-1."),
          vector = null,
        ),
      ),
    )
    assertThat(searchRepo.search("report").map { it.documentId }).containsExactly(reportId)
    assertThat(searchRepo.search("report-1").map { it.documentId }).containsExactly(reportId)

    val caseFoldId = DocumentId("Documents/turkish-casefold.txt")
    val caseFoldText = "İ".repeat(400) + " CaseFold marker summary " + "routine appendix details ".repeat(35)
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = caseFoldId,
          displayName = "turkish-casefold.txt",
          type = DocumentType.TEXT,
          sizeBytes = caseFoldText.length.toLong(),
          lastModifiedEpochMillis = 3_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(caseFoldId, pageNumber = 1, chunkIndex = 0, text = caseFoldText),
          vector = null,
        ),
      ),
    )
    val caseFoldHits = searchRepo.search("casefold")
    assertThat(caseFoldHits).hasSize(1)
    assertThat(caseFoldHits.single().snippet.length).isAtMost(600)
    assertThat(caseFoldHits.single().snippet).startsWith("…")
    assertThat(caseFoldHits.single().snippet).endsWith("…")
    assertThat(caseFoldHits.single().snippet).contains("CaseFold")
  }

  @Test
  fun observeSearchDiscovery_shortCircuitsCountsOnlyAndDebouncesBursts(): Unit = runBlocking {
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val emissions = kotlinx.coroutines.channels.Channel<dev.bongballe.libs.model.SearchDiscoverySnapshot>(
      kotlinx.coroutines.channels.Channel.UNLIMITED,
    )
    var metadataReads = 0
    var dossierReads = 0
    var chunkReads = 0
    val countingStore = object : IndexStore by store {
      override fun observeIndexChanges(): Flow<Unit> = changes
      override fun getAllDocumentMetadata(): List<DocumentMetadata> {
        metadataReads++
        return store.getAllDocumentMetadata()
      }
      override fun getAllDossiers(): List<Dossier> {
        dossierReads++
        return store.getAllDossiers()
      }
      override fun getLeadingChunkTextsForDocuments(
        ids: Set<DocumentId>,
        maxChunksPerDoc: Int,
      ): Map<DocumentId, List<String>> {
        chunkReads++
        return store.getLeadingChunkTextsForDocuments(ids, maxChunksPerDoc)
      }
    }
    val repo = DefaultSearchRepository(
      store = countingStore,
      embedder = DeterministicHashEmbedder(),
      ioContext = Dispatchers.Unconfined,
      discoveryDebounceMillis = 300L,
    )
    val collectJob = launch(Dispatchers.Unconfined) {
      repo.observeSearchDiscovery(maxSuggestions = 0).collect { emissions.trySend(it) }
    }

    // First emission is immediate (0 ms delay) and skips dossier/chunk queries when maxSuggestions <= 0.
    changes.emit(Unit)
    withTimeout(5_000L) { emissions.receive() }
    assertThat(metadataReads).isEqualTo(1)
    assertThat(dossierReads).isEqualTo(0)
    assertThat(chunkReads).isEqualTo(0)

    // Back-to-back burst of 5 updates coalesces into a single trailing read after the debounce window.
    val addedId = DocumentId("Downloads/debounced.txt")
    store.upsertDocument(
      document = IndexedDocument(
        metadata = DocumentMetadata(
          id = addedId,
          displayName = "debounced.txt",
          type = DocumentType.TEXT,
          sizeBytes = 32L,
          lastModifiedEpochMillis = 2_000L,
          extractionStatus = ExtractionStatus.INDEXED,
        ),
        documentVector = null,
      ),
      chunks = listOf(
        IndexedChunk(
          chunk = DocumentChunk(addedId, pageNumber = 1, chunkIndex = 0, text = "Debounced update content"),
          vector = null,
        ),
      ),
    )
    repeat(5) { changes.tryEmit(Unit) }
    val second = withTimeout(5_000L) { emissions.receive() }
    assertThat(second.searchableDocumentCount).isEqualTo(1)
    assertThat(metadataReads).isEqualTo(2)
    assertThat(dossierReads).isEqualTo(0)
    assertThat(chunkReads).isEqualTo(0)

    collectJob.cancel()
  }
}
