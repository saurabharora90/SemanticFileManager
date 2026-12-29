package dev.bongballe.libs.redact

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PiiEntityDetectorTest {

  private val detector = RegexPiiEntityDetector()

  @Test
  fun detect_returnsAllDistinctEntitiesWithinSameTextBox(): Unit = runBlocking {
    val line = TextBox(
      text = "Contact alice@example.com or 555-234-5678",
      bounds = NormalizedRect(0.1f, 0.2f, 0.9f, 0.3f),
    )
    val regions = detector.detect(DocumentPage(pageNumber = 1, text = line.text, textBoxes = listOf(line)))

    assertThat(regions.map { it.kind }).containsExactly(PiiKind.EMAIL, PiiKind.PHONE)
  }

  @Test
  fun detect_rejectsOrdinaryBankStatementPhrases() = runBlocking {
    val boxes = listOf("Account statement", "Account summary", "Account balance", "Routing instructions")
      .mapIndexed { idx, text ->
        TextBox(
          text = text,
          bounds = NormalizedRect(0.1f, idx * 0.1f, 0.8f, idx * 0.1f + 0.08f),
        )
      }
    val regions = detector.detect(DocumentPage(pageNumber = 1, text = "", textBoxes = boxes))
    assertThat(regions).isEmpty()
  }

  @Test
  fun detect_supportsInternationalPhonesFinancialIdsAndNationalIds() = runBlocking {
    val cases = listOf(
      "Call +44 20 7946 0958" to PiiKind.PHONE,
      "Tel: 020 7946 0958" to PiiKind.PHONE,
      "WhatsApp +91 98765 43210" to PiiKind.PHONE,
      "SWIFT: DEUTDEFF500" to PiiKind.ACCOUNT_OR_ROUTING,
      "IFSC: HDFC0001234" to PiiKind.ACCOUNT_OR_ROUTING,
      "Sort code: 12-34-56" to PiiKind.ACCOUNT_OR_ROUTING,
      "BSB: 062 000" to PiiKind.ACCOUNT_OR_ROUTING,
      "Transit: 01234" to PiiKind.ACCOUNT_OR_ROUTING,
      "Passport No: N8123456 issued today" to PiiKind.NATIONAL_ID,
      "Passport: P12345" to PiiKind.NATIONAL_ID,
      "Aadhaar: 2345 6789 0123" to PiiKind.NATIONAL_ID,
      "NINO: QQ 12 34 56 C" to PiiKind.NATIONAL_ID,
      "SIN: 123 456 789" to PiiKind.NATIONAL_ID,
    )
    for ((text, expectedKind) in cases) {
      val page = DocumentPage(
        pageNumber = 1,
        text = text,
        textBoxes = listOf(TextBox(text = text, bounds = NormalizedRect(0.1f, 0.1f, 0.9f, 0.2f))),
      )
      val regions = detector.detect(page)
      assertThat(regions.map { it.kind }).contains(expectedKind)
    }

    val passportMatch = detector.detectAllPii("Passport No: N8123456 issued today").single()
    assertThat(passportMatch.second).doesNotContain("issued")

    val isoDateNotPhone = detector.detectAllPii("Tel: 2027-03-15")
    assertThat(isoDateNotPhone).isEmpty()
  }
}
