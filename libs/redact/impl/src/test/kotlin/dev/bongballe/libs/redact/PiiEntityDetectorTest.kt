package dev.bongballe.libs.redact

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class PiiEntityDetectorTest {

  private val detector = RegexPiiEntityDetector()

  @Test
  fun detectAllPii_returnsMultipleDistinctEntitiesAndTrimsTrailingWords() {
    val combined = detector.detectAllPii("Contact alice@example.com or 555-234-5678")
    assertThat(combined.map { it.first }).containsExactly(PiiKind.EMAIL, PiiKind.PHONE)

    val passportMatch = detector.detectAllPii("Passport No: N8123456 issued today").single()
    assertThat(passportMatch.first).isEqualTo(PiiKind.NATIONAL_ID)
    assertThat(passportMatch.second).doesNotContain("issued")
  }

  @Test
  fun detectAllPii_matchesIbanBeforeLuhnPassingCreditCardSubstring() {
    // 16-digit numeric tail passes Luhn; the full IBAN must win as ACCOUNT_OR_ROUTING.
    val iban = "DE89 3704 0044 0532 0130 00"
    val numericTail = "4111111111111111"
    assertThat(detector.passesLuhn(numericTail)).isTrue()
    val luhnIban = "DE89 $numericTail"
    val matches = detector.detectAllPii(luhnIban)
    assertThat(matches).hasSize(1)
    assertThat(matches.single().first).isEqualTo(PiiKind.ACCOUNT_OR_ROUTING)
    assertThat(matches.single().second).isEqualTo(luhnIban)

    val standardIban = detector.detectAllPii(iban)
    assertThat(standardIban.single().first).isEqualTo(PiiKind.ACCOUNT_OR_ROUTING)
  }

  @Test
  fun detectAllPii_isImmuneToTurkishLocaleCaseFolding() {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag("tr-TR"))
    try {
      assertThat(detector.detectAllPii("IFSC: hdfc0001234").map { it.first })
        .containsExactly(PiiKind.ACCOUNT_OR_ROUTING)
      assertThat(detector.detectAllPii("SWIFT: deutdeff500").map { it.first })
        .containsExactly(PiiKind.ACCOUNT_OR_ROUTING)
    } finally {
      Locale.setDefault(previous)
    }
  }
}
