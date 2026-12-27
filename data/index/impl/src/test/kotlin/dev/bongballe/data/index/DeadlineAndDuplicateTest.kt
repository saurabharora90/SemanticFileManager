package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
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
  fun deadlineExtractor_preservesAbbreviatedMonthsAndDecimalAmounts() {
    val page = DocumentPage(
      pageNumber = 1,
      text = "Amount due is $84.20 by Jan. 15, 2027. Date of birth: 1991-04-12.",
    )
    val deadlines = deadlineExtractor.extract(
      documentId = DocumentId("Documents/electric.pdf"),
      displayName = "electric.pdf",
      pages = listOf(page),
      nowEpochMillis = 1_000L,
    )

    assertThat(deadlines).hasSize(1)
    assertThat(deadlines[0].dueDateIso).isEqualTo("2027-01-15")
    assertThat(deadlines[0].contextSnippet).contains("$84.20")
    assertThat(deadlines[0].contextSnippet).contains("Jan. 15, 2027")
  }

  @Test
  fun duplicateDetector_keepsFixedAmountRecurringMonthlyBillsSeparate() {
    val vec = VectorMath.l2Normalize(FloatArray(256) { if (it == 0) 1f else 0f })
    val janBill = IndexedDocument(
      metadata = meta("Documents/rent-jan.pdf", sha256 = "sha_jan"),
      documentVector = vec,
      extractedNumbers = DuplicateDetector.extractDistinctiveNumbers("Rent due $2,450.00 for January 1, 2026"),
    )
    val febBill = IndexedDocument(
      metadata = meta("Documents/rent-feb.pdf", sha256 = "sha_feb"),
      documentVector = vec,
      extractedNumbers = DuplicateDetector.extractDistinctiveNumbers("Rent due $2,450.00 for February 1, 2026"),
    )

    assertThat(duplicateDetector.detect(listOf(janBill, febBill))).isEmpty()
    assertThat(DuplicateDetector.numbersAndMonthsMatch(emptySet(), emptySet())).isFalse()
  }

  @Test
  fun duplicateDetector_requiresContentSimilarityForVersionChains() {
    val vecA = VectorMath.l2Normalize(FloatArray(256) { if (it == 0) 1f else 0f })
    val vecB = VectorMath.l2Normalize(FloatArray(256) { if (it == 1) 1f else 0f })
    val receipt1 = IndexedDocument(
      metadata = meta("Documents/receipt.pdf", sha256 = "sha_1"),
      documentVector = vecA,
    )
    val unrelatedReceipt = IndexedDocument(
      metadata = meta("Download/receipt (1).pdf", sha256 = "sha_2"),
      documentVector = vecB,
    )
    assertThat(duplicateDetector.detect(listOf(receipt1, unrelatedReceipt))).isEmpty()

    val similarReceipt = IndexedDocument(
      metadata = meta("Download/receipt (1).pdf", sha256 = "sha_3", modified = 2_000L),
      documentVector = vecA,
    )
    val groups = duplicateDetector.detect(listOf(receipt1, similarReceipt))
    assertThat(groups).hasSize(1)
    assertThat(groups[0].kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups[0].suggestedKeepId).isEqualTo(similarReceipt.metadata.id)
  }

  private fun meta(
    relativePath: String,
    sha256: String,
    modified: Long = 1_000L,
  ) = DocumentMetadata(
    id = DocumentId(relativePath),
    displayName = relativePath.substringAfterLast('/'),
    type = DocumentType.PDF,
    scanRoot = ScanRoot.DOCUMENTS,
    sizeBytes = 1024L,
    lastModifiedEpochMillis = modified,
    sha256 = sha256,
  )
}
