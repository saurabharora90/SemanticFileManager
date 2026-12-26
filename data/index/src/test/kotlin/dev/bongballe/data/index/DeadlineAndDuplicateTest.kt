package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.ScanRoot
import org.junit.Test

class DeadlineAndDuplicateTest {

  private val deadlineExtractor = DeadlineExtractor()
  private val duplicateDetector = DuplicateDetector()

  @Test
  fun deadlineExtractor_picksDateAfterCueWordAndSupportsCommonFormats() {
    val doc = sampleMeta("Documents/lease-2026.pdf", DocumentType.PDF, sizeBytes = 1000L)
    val pages = listOf(
      DocumentPage(
        1,
        "Lease begins Feb 1, 2027 and ends Jul 31, 2028. " +
          "Renters insurance renews on 2027-11-15. " +
          "Electric bill of $84.20 is due 03/03/2027. " +
          "Warranty valid until March 2029.",
      ),
    )

    val deadlines = deadlineExtractor.extract(doc, pages, createdAtEpochMillis = 1_000L)

    assertThat(deadlines.map { it.dueDateIso }).containsExactly(
      "2028-07-31",
      "2027-11-15",
      "2027-03-03",
      "2029-03-01",
    )
  }

  @Test
  fun duplicateDetector_keepsHighestResolutionCopyForDHashImageDuplicates() {
    val lowRes = IndexedDocument(
      metadata = sampleMeta(
        path = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/receipt_wa.jpg",
        type = DocumentType.IMAGE,
        sizeBytes = 180_000L,
        dHash = 0b10101010_11001100L,
        widthPx = 1080,
        heightPx = 1440,
      ),
      documentVector = null,
    )
    val highRes = IndexedDocument(
      metadata = sampleMeta(
        path = "Pictures/Screenshots/receipt_orig.png",
        type = DocumentType.IMAGE,
        sizeBytes = 920_000L,
        // 2-bit Hamming distance simulates JPEG recompression/resizing.
        dHash = 0b10101010_11001111L,
        widthPx = 3024,
        heightPx = 4032,
      ),
      documentVector = null,
    )

    val groups = duplicateDetector.detect(listOf(lowRes, highRes))

    assertThat(groups).hasSize(1)
    assertThat(groups[0].kind).isEqualTo(DuplicateKind.NEAR)
    assertThat(groups[0].suggestedKeepId).isEqualTo(highRes.metadata.id)
    assertThat(groups[0].reclaimableBytes).isEqualTo(180_000L)
  }

  @Test
  fun duplicateDetector_groupsVersionChainsAndKeepsNewest() {
    val v1 = IndexedDocument(
      metadata = sampleMeta("Documents/lease.pdf", DocumentType.PDF, sizeBytes = 400L, modified = 100L),
      documentVector = null,
    )
    val v2 = IndexedDocument(
      metadata = sampleMeta("Documents/lease-final.pdf", DocumentType.PDF, sizeBytes = 420L, modified = 200L),
      documentVector = null,
    )
    val v3 = IndexedDocument(
      metadata = sampleMeta("Download/lease-final-2 (1).pdf", DocumentType.PDF, sizeBytes = 430L, modified = 300L),
      documentVector = null,
    )

    val groups = duplicateDetector.detect(listOf(v1, v2, v3))

    assertThat(groups).hasSize(1)
    assertThat(groups[0].kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups[0].suggestedKeepId).isEqualTo(v3.metadata.id)
  }

  @Test
  fun duplicateDetector_preventsFalsePositivesOnSameTemplateBillsWithDifferentAmounts() {
    val sharedVector = floatArrayOf(1f, 0f, 0f, 0f)
    val janBill = IndexedDocument(
      metadata = sampleMeta("Download/electric-jan.pdf", DocumentType.PDF, sizeBytes = 200L),
      documentVector = sharedVector,
      extractedNumbers = duplicateDetector.extractSignificantNumbers("Electric bill total $84.20"),
    )
    val febBill = IndexedDocument(
      metadata = sampleMeta("Download/electric-feb.pdf", DocumentType.PDF, sizeBytes = 205L),
      documentVector = sharedVector,
      extractedNumbers = duplicateDetector.extractSignificantNumbers("Electric bill total $99.10"),
    )

    assertThat(duplicateDetector.detect(listOf(janBill, febBill))).isEmpty()
  }

  private fun sampleMeta(
    path: String,
    type: DocumentType,
    sizeBytes: Long,
    modified: Long = 1_000L,
    dHash: Long? = null,
    widthPx: Int? = null,
    heightPx: Int? = null,
  ) = DocumentMetadata(
    id = DocumentId(path),
    displayName = path.substringAfterLast('/'),
    type = type,
    scanRoot = if (type == DocumentType.IMAGE) ScanRoot.SCREENSHOTS else ScanRoot.DOCUMENTS,
    sizeBytes = sizeBytes,
    lastModifiedEpochMillis = modified,
    dHash = dHash,
    imageWidthPx = widthPx,
    imageHeightPx = heightPx,
  )
}
