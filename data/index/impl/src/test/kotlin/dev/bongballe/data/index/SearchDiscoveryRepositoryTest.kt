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
import kotlinx.coroutines.flow.first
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
    store.writeFingerprint(IndexFingerprint(indexVersion = 4))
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
          chunk = DocumentChunk(imgId, pageNumber = 1, chunkIndex = 0, text = "Cedarhome wireless password"),
          vector = null,
        ),
      ),
    )

    val afterDocs = withTimeout(5_000L) {
      searchRepo.observeSearchDiscovery().first { it.totalSearchableCount == 2 }
    }
    assertThat(afterDocs.searchableDocumentCount).isEqualTo(1)
    assertThat(afterDocs.searchableImageCount).isEqualTo(1)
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
  fun search_populatesDocumentTypeForPdfAndImageHits(): Unit = runBlocking {
    val pdfId = DocumentId("Documents/espresso-manual.pdf")
    val imgId = DocumentId("Screenshots/espresso-receipt.jpg")
    store.writeFingerprint(IndexFingerprint(indexVersion = 4))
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

    for (idx in 1..3) {
      val fillerId = DocumentId("Documents/notes_$idx.txt")
      store.upsertDocument(
        document = IndexedDocument(
          metadata = DocumentMetadata(
            id = fillerId,
            displayName = "notes_$idx.txt",
            type = DocumentType.TEXT,
            sizeBytes = 256L,
            lastModifiedEpochMillis = 500L + idx,
            extractionStatus = ExtractionStatus.INDEXED,
          ),
          documentVector = null,
        ),
        chunks = listOf(
          IndexedChunk(
            chunk = DocumentChunk(fillerId, pageNumber = 1, chunkIndex = 0, text = "Meeting agenda groceries calendar"),
            vector = null,
          ),
        ),
      )
    }

    val hits = searchRepo.search("warranty")
    assertThat(hits.map { it.documentId to it.documentType }).containsExactly(
      pdfId to DocumentType.PDF,
      imgId to DocumentType.IMAGE,
    )
  }
}
