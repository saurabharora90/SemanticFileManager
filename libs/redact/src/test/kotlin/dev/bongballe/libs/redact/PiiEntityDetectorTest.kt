package dev.bongballe.libs.redact

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import org.junit.Test

class PiiEntityDetectorTest {

  private val detector = RegexPiiEntityDetector()

  @Test
  fun detectsSsnValidCreditCardEmailPhoneAndAccountBoxes() {
    val page = DocumentPage(
      pageNumber = 1,
      text = "Payroll statement",
      textBoxes = listOf(
        TextBox("SSN: 123-45-6789", NormalizedRect(0.1f, 0.1f, 0.4f, 0.15f)),
        TextBox("Card 4111 1111 1111 1111", NormalizedRect(0.1f, 0.2f, 0.5f, 0.25f)),
        TextBox("Contact jane.doe@example.com", NormalizedRect(0.1f, 0.3f, 0.5f, 0.35f)),
        TextBox("Call (415) 555-0199", NormalizedRect(0.1f, 0.4f, 0.45f, 0.45f)),
        TextBox("Routing # 021000021", NormalizedRect(0.1f, 0.5f, 0.45f, 0.55f)),
        TextBox("Total due: $2,400.00 on 2026-11-15", NormalizedRect(0.1f, 0.6f, 0.6f, 0.65f)),
      ),
    )

    val regions = detector.detect(page)

    assertThat(regions.map { it.kind }).containsExactly(
      PiiKind.SSN,
      PiiKind.CREDIT_CARD,
      PiiKind.EMAIL,
      PiiKind.PHONE,
      PiiKind.ACCOUNT_OR_ROUTING,
    ).inOrder()
    assertThat(regions.first().bounds).isEqualTo(NormalizedRect(0.1f, 0.1f, 0.4f, 0.15f))
  }

  @Test
  fun rejectsInvalidLuhnCardNumbersAndInvalidSsnPrefixes() {
    // Fails Luhn check (last digit changed from 1 to 2).
    assertThat(detector.detectFirstPii("Order 4111 1111 1111 1112")).isNull()
    // Invalid SSN area numbers (000, 666, 9xx).
    assertThat(detector.detectFirstPii("Ref 000-12-3456")).isNull()
    assertThat(detector.detectFirstPii("Ref 666-12-3456")).isNull()
    assertThat(detector.detectFirstPii("Ref 901-12-3456")).isNull()
    // Ordinary invoice number without cue word should not false-positive.
    assertThat(detector.detectFirstPii("Invoice 20260415")).isNull()
  }
}
