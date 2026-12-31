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
    val pdf = doc("Documents/lease.pdf", DocumentType.PDF, modifiedAt = 5_000L)
    val img = doc("DCIM/Screenshots/router.jpg", DocumentType.IMAGE, modifiedAt = 6_000L)
    val docs = listOf(pdf, img)
    val dossiers = listOf(
      dossier("d1", "Documents", listOf("Documents/lease.pdf")),
      dossier("d2", "Apartment Lease", listOf("Documents/lease.pdf"), pinned = true),
      dossier("d3", "Japan Trip", listOf("Documents/lease.pdf", "DCIM/Screenshots/router.jpg")),
    )
    val chunks = mapOf(
      img.id to listOf("Router label cedarhome wifi password ready"),
      pdf.id to listOf("Agreement renewable warranty deposit clauses"),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = docs,
      dossiers = dossiers,
      leadingChunks = chunks,
      maxSuggestions = 4,
    )

    assertThat(snapshot.searchableDocumentCount).isEqualTo(1)
    assertThat(snapshot.searchableImageCount).isEqualTo(1)
    assertThat(snapshot.totalSearchableCount).isEqualTo(2)
    assertThat(snapshot.suggestions.map { it.source }).containsExactly(
      SearchSuggestionSource.COLLECTION,
      SearchSuggestionSource.OCR_IMAGE,
      SearchSuggestionSource.COLLECTION,
      SearchSuggestionSource.DOCUMENT,
    ).inOrder()
    assertThat(snapshot.suggestions[0]).isEqualTo(
      SearchSuggestion("Apartment Lease", SearchSuggestionSource.COLLECTION),
    )
    assertThat(snapshot.suggestions[2]).isEqualTo(
      SearchSuggestion("Japan Trip", SearchSuggestionSource.COLLECTION),
    )
  }

  @Test
  fun build_filtersGenericCollectionsThreeDigitCodesAndDuplicates() {
    val img = doc("Screenshots/receipt.jpg", DocumentType.IMAGE, modifiedAt = 1_000L)
    val pdf = doc("Documents/warranty.pdf", DocumentType.PDF, modifiedAt = 2_000L)
    val dossiers = listOf(
      dossier("generic", "Photos", listOf(img.id.relativePath)),
      dossier("dup", "Warranty", listOf(pdf.id.relativePath)),
    )
    val chunks = mapOf(
      img.id to listOf("acct123456 98765 pin4829 espresso"),
      pdf.id to listOf("warranty boiler"),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = listOf(img, pdf),
      dossiers = dossiers,
      leadingChunks = chunks,
      maxSuggestions = 4,
    )

    assertThat(snapshot.suggestions).containsExactly(
      SearchSuggestion("Warranty", SearchSuggestionSource.COLLECTION),
      SearchSuggestion("espresso", SearchSuggestionSource.OCR_IMAGE),
      SearchSuggestion("boiler", SearchSuggestionSource.DOCUMENT),
    ).inOrder()
  }

  @Test
  fun build_respectsMaxSuggestionsCap() {
    val img = doc("Screenshots/a.jpg", DocumentType.IMAGE)
    val pdf = doc("Documents/b.pdf", DocumentType.PDF)
    val dossiers = listOf(
      dossier("d1", "Apartment Lease", listOf(pdf.id.relativePath), pinned = true),
      dossier("d2", "Japan Trip", listOf(pdf.id.relativePath)),
    )
    val chunks = mapOf(
      img.id to listOf("cedarhome wifi password"),
      pdf.id to listOf("insurance deductible policy"),
    )

    val snapshot = SearchSuggestionBuilder.build(
      documents = listOf(img, pdf),
      dossiers = dossiers,
      leadingChunks = chunks,
      maxSuggestions = 2,
    )

    assertThat(snapshot.suggestions).hasSize(2)
    assertThat(snapshot.suggestions[0].source).isEqualTo(SearchSuggestionSource.COLLECTION)
    assertThat(snapshot.suggestions[1].source).isEqualTo(SearchSuggestionSource.OCR_IMAGE)
  }
}
