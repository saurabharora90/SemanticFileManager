package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.VectorMath
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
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

  @Test
  fun deadlineExtractor_supportsInternationalDatesLocalesAndClauseScoping() {
    val germanExtractor = DeadlineExtractor { java.util.Locale.GERMANY }
    val germanPage = DocumentPage(
      pageNumber = 1,
      text = "Zahlung fällig bis 15. März 2027. Der Vertrag beginnt am 01.02.2026 und endet am 31.07.2027.",
    )
    val germanDates = germanExtractor.extract(
      documentId = DocumentId("Documents/vertrag.pdf"),
      displayName = "vertrag.pdf",
      pages = listOf(germanPage),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(germanDates).containsExactly("2027-03-15", "2027-07-31")

    val ukExtractor = DeadlineExtractor { java.util.Locale.UK }
    val ukPage = DocumentPage(1, "Renewal due 03/08/2027. Invoice date 01/02/2027.")
    val ukDates = ukExtractor.extract(
      documentId = DocumentId("Documents/uk_policy.pdf"),
      displayName = "uk_policy.pdf",
      pages = listOf(ukPage),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(ukDates).containsExactly("2027-08-03")

    val usExtractor = DeadlineExtractor { java.util.Locale.US }
    val usDates = usExtractor.extract(
      documentId = DocumentId("Documents/us_policy.pdf"),
      displayName = "us_policy.pdf",
      pages = listOf(DocumentPage(1, "Renewal due 03/08/2027.")),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(usDates).containsExactly("2027-03-08")

    val frenchExtractor = DeadlineExtractor { java.util.Locale.FRANCE }
    val frDates = frenchExtractor.extract(
      documentId = DocumentId("Documents/fr_notice.pdf"),
      displayName = "fr_notice.pdf",
      pages = listOf(DocumentPage(1, "Échéance le 15 février 2027. Valable jusqu'au mars 2028.")),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(frDates).containsExactly("2027-02-15", "2028-03-31")

    // Sentence boundaries must still split after years and currency amounts.
    val splitAfterYear = usExtractor.extract(
      documentId = DocumentId("Documents/policy_split.pdf"),
      displayName = "policy_split.pdf",
      pages = listOf(
        DocumentPage(1, "Policy issued Jan 1, 2026. Payment due 2027-04-01. Rent is $2,400. Lease ends 2027-06-30."),
      ),
      nowEpochMillis = 1_000L,
    ).map { it.dueDateIso }
    assertThat(splitAfterYear).containsExactly("2027-04-01", "2027-06-30")
  }

  @Test
  fun duplicateDetector_chainsTextlessFilesOnlyWithinSameParentFolder() {
    val sameA = IndexedDocument(meta("Projects/report.pdf", sha256 = "a", modified = 1_000L), documentVector = null)
    val sameB = IndexedDocument(meta("Projects/report (1).pdf", sha256 = "b", modified = 2_000L), documentVector = null)
    val otherFolder =
      IndexedDocument(meta("Archive/report (2).pdf", sha256 = "c", modified = 3_000L), documentVector = null)

    val groups = duplicateDetector.detect(listOf(sameA, sameB, otherFolder))
    assertThat(groups).hasSize(1)
    assertThat(groups[0].kind).isEqualTo(DuplicateKind.VERSION_CHAIN)
    assertThat(groups[0].members.map { it.id.relativePath })
      .containsExactly("Projects/report.pdf", "Projects/report (1).pdf")
    assertThat(groups[0].suggestedKeepId).isEqualTo(sameB.metadata.id)
  }

  private fun meta(
    relativePath: String,
    sha256: String,
    modified: Long = 1_000L,
  ) = DocumentMetadata(
    id = DocumentId(relativePath),
    displayName = relativePath.substringAfterLast('/'),
    type = DocumentType.PDF,
    sizeBytes = 1024L,
    lastModifiedEpochMillis = modified,
    sha256 = sha256,
  )
}
