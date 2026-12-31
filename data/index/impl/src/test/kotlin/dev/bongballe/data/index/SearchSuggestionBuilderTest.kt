package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource
import org.junit.Test

class SearchSuggestionBuilderTest {

  private fun doc(
    path: String,
    type: DocumentType,
    status: ExtractionStatus = ExtractionStatus.INDEXED,
    trashedAt: Long? = null,
    modifiedAt: Long = 1_000L,
  ): DocumentMetadata = DocumentMetadata(
    id = DocumentId(path),
    displayName = path.substringAfterLast('/'),
    type = type,
    sizeBytes = 1_024L,
    lastModifiedEpochMillis = modifiedAt,
    extractionStatus = status,
    trashedAtEpochMillis = trashedAt,
  )

  private fun dossier(
    id: String,
    name: String,
    docIds: List<String>,
    pinned: Boolean = false,
  ): Dossier = Dossier(
    id = id,
    name = name,
    documentIds = docIds.map(::DocumentId),
    isPinned = pinned,
  )

  @Test
  fun build_emptyOrZeroTextIndexReturnsZeroCountsAndNoSuggestions() {
    val docs = listOf(
      doc("Downloads/archive.zip", DocumentType.OTHER, ExtractionStatus.METADATA_ONLY),
      doc("DCIM/photo.jpg", DocumentType.IMAGE, ExtractionStatus.PENDING),
      doc("Documents/corrupt.pdf", DocumentType.PDF, ExtractionStatus.FAILED),
      doc("Documents/old.pdf", DocumentType.PDF, ExtractionStatus.INDEXED, trashedAt = 9_999L),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = docs,
      dossiers = emptyList(),
      leadingChunks = emptyMap(),
      maxSuggestions = 4,
    )

    assertThat(snapshot).isEqualTo(SearchDiscoverySnapshot())
  }

  @Test
  fun build_interleavesCollectionAndOcrAndDocumentSuggestions() {
    val pdfA = doc("Documents/lease.pdf", DocumentType.PDF, modifiedAt = 5_000L)
    val pdfB = doc("Documents/addendum.pdf", DocumentType.PDF, modifiedAt = 5_500L)
    val imgA = doc("DCIM/Screenshots/router.jpg", DocumentType.IMAGE, modifiedAt = 6_000L)
    val imgB = doc("DCIM/Screenshots/modem.jpg", DocumentType.IMAGE, modifiedAt = 6_500L)
    val docs = listOf(pdfA, pdfB, imgA, imgB)
    val dossiers = listOf(
      dossier("d1", "Documents", listOf(pdfA.id.relativePath)),
      dossier("d2", "Apartment Lease", listOf(pdfA.id.relativePath), pinned = true),
      dossier("d3", "Japan Trip", listOf(pdfA.id.relativePath, imgA.id.relativePath)),
    )
    val chunks = mapOf(
      imgA.id to listOf("Router label cedarhome wifi ready"),
      imgB.id to listOf("Guest cedarhome network setup"),
      pdfA.id to listOf("Agreement renewable warranty deposit clauses"),
      pdfB.id to listOf("Extended warranty renewal addendum"),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = docs,
      dossiers = dossiers,
      leadingChunks = chunks,
      maxSuggestions = 4,
    )

    assertThat(snapshot.searchableDocumentCount).isEqualTo(2)
    assertThat(snapshot.searchableImageCount).isEqualTo(2)
    assertThat(snapshot.totalSearchableCount).isEqualTo(4)
    assertThat(snapshot.suggestions.map { it.source }).containsExactly(
      SearchSuggestionSource.COLLECTION,
      SearchSuggestionSource.OCR_IMAGE,
      SearchSuggestionSource.COLLECTION,
      SearchSuggestionSource.DOCUMENT,
    ).inOrder()
    assertThat(snapshot.suggestions[0]).isEqualTo(
      SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
    )
    assertThat(snapshot.suggestions[1]).isEqualTo(
      SearchSuggestion("cedarhome", SearchSuggestionSource.OCR_IMAGE),
    )
    assertThat(snapshot.suggestions[2]).isEqualTo(
      SearchSuggestion("Japan Trip", SearchSuggestionSource.COLLECTION),
    )
    assertThat(snapshot.suggestions[3]).isEqualTo(
      SearchSuggestion("warranty", SearchSuggestionSource.DOCUMENT),
    )
  }

  @Test
  fun build_filtersZeroTextImagesStopwordsSecretsAndUnreinforcedSingleDocTokens() {
    val blankImg = doc("DCIM/Camera/IMG_1001.jpg", DocumentType.IMAGE, modifiedAt = 9_000L)
    val singleSecretImg = doc("Screenshots/IMG_1002.jpg", DocumentType.IMAGE, modifiedAt = 8_000L)
    val receiptImg = doc("Screenshots/espresso.jpg", DocumentType.IMAGE, modifiedAt = 7_000L)
    val pdfA = doc("Documents/boiler_manual.pdf", DocumentType.PDF, modifiedAt = 6_000L)
    val pdfB = doc("Documents/service_guide.pdf", DocumentType.PDF, modifiedAt = 5_000L)
    val dossiers = listOf(
      dossier("generic", "Photos", listOf(receiptImg.id.relativePath)),
      dossier("dup", "Warranty", listOf(pdfA.id.relativePath)),
    )
    val chunks = mapOf(
      singleSecretImg.id to listOf("acct123456 abcdsecret alphaonly about before please there which would"),
      receiptImg.id to listOf("espresso order receipt"),
      pdfA.id to listOf("about after before please there their which would between because warranty boiler"),
      pdfB.id to listOf("about after before please there their which would boiler maintenance"),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = listOf(blankImg, singleSecretImg, receiptImg, pdfA, pdfB),
      dossiers = dossiers,
      leadingChunks = chunks,
      maxSuggestions = 4,
      imageIdsWithText = setOf(singleSecretImg.id, receiptImg.id),
    )

    assertThat(snapshot.searchableImageCount).isEqualTo(2)
    assertThat(snapshot.suggestions).containsExactly(
      SearchSuggestion("Warranty", SearchSuggestionSource.COLLECTION),
      SearchSuggestion("espresso", SearchSuggestionSource.OCR_IMAGE),
      SearchSuggestion("boiler", SearchSuggestionSource.DOCUMENT),
    ).inOrder()
  }

  @Test
  fun build_backfillsMoreThanTwoCollectionsWhenNoChunkCandidatesExist() {
    val pdf = doc("Documents/a.pdf", DocumentType.PDF)
    val dossiers = listOf(
      dossier("d1", "Apartment Lease", listOf(pdf.id.relativePath), pinned = true),
      dossier("d2", "Japan Trip", listOf(pdf.id.relativePath)),
      dossier("d3", "Car Maintenance", listOf(pdf.id.relativePath)),
      dossier("d4", "Home Insurance", listOf(pdf.id.relativePath)),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = listOf(pdf),
      dossiers = dossiers,
      leadingChunks = emptyMap(),
      maxSuggestions = 4,
    )

    assertThat(snapshot.suggestions).containsExactly(
      SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
      SearchSuggestion("Car Maintenance", SearchSuggestionSource.COLLECTION),
      SearchSuggestion("Home Insurance", SearchSuggestionSource.COLLECTION),
      SearchSuggestion("Japan Trip", SearchSuggestionSource.COLLECTION),
    ).inOrder()
  }

  @Test
  fun build_respectsMaxSuggestionsCap() {
    val imgA = doc("Screenshots/router_a.jpg", DocumentType.IMAGE)
    val imgB = doc("Screenshots/router_b.jpg", DocumentType.IMAGE)
    val pdf = doc("Documents/b.pdf", DocumentType.PDF)
    val dossiers = listOf(
      dossier("d1", "Apartment Lease", listOf(pdf.id.relativePath), pinned = true),
      dossier("d2", "Japan Trip", listOf(pdf.id.relativePath)),
    )
    val chunks = mapOf(
      imgA.id to listOf("cedarhome wifi"),
      imgB.id to listOf("cedarhome guest"),
      pdf.id to listOf("insurance deductible policy"),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = listOf(imgA, imgB, pdf),
      dossiers = dossiers,
      leadingChunks = chunks,
      maxSuggestions = 2,
    )

    assertThat(snapshot.suggestions).hasSize(2)
    assertThat(snapshot.suggestions[0].source).isEqualTo(SearchSuggestionSource.COLLECTION)
    assertThat(snapshot.suggestions[1].source).isEqualTo(SearchSuggestionSource.OCR_IMAGE)
  }
}
