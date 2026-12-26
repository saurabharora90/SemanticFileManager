package dev.bongballe.libs.redact

import android.view.textclassifier.TextClassifier
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import org.junit.Test

class CompositePiiEntityDetectorTest {

  private class FakeSystemEntityClassifier(private val entitiesByText: Map<String, List<DetectedEntitySpan>>) :
    SystemEntityClassifier {
    var invocationCount = 0
      private set

    override fun classify(text: String): List<DetectedEntitySpan> {
      invocationCount++
      return entitiesByText[text].orEmpty()
    }
  }

  @Test
  fun compositeDetector_prefersRegexAndFallsBackToSystemClassifierForAddresses() {
    val addressBox = TextBox(
      text = "742 Evergreen Terrace, Springfield, IL 62704",
      bounds = NormalizedRect(0.1f, 0.1f, 0.9f, 0.2f),
    )
    val ssnBox = TextBox(
      text = "SSN: 123-45-6789",
      bounds = NormalizedRect(0.1f, 0.25f, 0.5f, 0.35f),
    )
    val lowConfidenceBox = TextBox(
      text = "Building 4",
      bounds = NormalizedRect(0.1f, 0.4f, 0.4f, 0.5f),
    )
    val fakeSystem = FakeSystemEntityClassifier(
      mapOf(
        addressBox.text to listOf(
          DetectedEntitySpan(
            kind = PiiKind.ADDRESS,
            matchedText = addressBox.text,
            confidence = 0.92f,
          ),
        ),
        ssnBox.text to listOf(
          DetectedEntitySpan(
            kind = PiiKind.PHONE,
            matchedText = "123-45-6789",
            confidence = 0.99f,
          ),
        ),
        lowConfidenceBox.text to listOf(
          DetectedEntitySpan(
            kind = PiiKind.ADDRESS,
            matchedText = "Building 4",
            confidence = 0.25f,
          ),
        ),
      ),
    )
    val detector = CompositePiiEntityDetector(
      regexDetector = RegexPiiEntityDetector(),
      systemEntityClassifier = fakeSystem,
    )

    val regions = detector.detect(
      DocumentPage(
        pageNumber = 1,
        text = "",
        textBoxes = listOf(addressBox, ssnBox, lowConfidenceBox),
      ),
    )

    assertThat(regions).hasSize(2)
    assertThat(regions[0].kind).isEqualTo(PiiKind.ADDRESS)
    assertThat(regions[0].bounds).isEqualTo(addressBox.bounds)
    assertThat(regions[1].kind).isEqualTo(PiiKind.SSN)
    assertThat(regions[1].bounds).isEqualTo(ssnBox.bounds)
    // SSN matched regex first, so system classifier was only called for the two non-regex boxes.
    assertThat(fakeSystem.invocationCount).isEqualTo(2)
  }

  @Test
  fun mapEntityType_mapsSupportedTypesAndIgnoresOthers() {
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_ADDRESS)).isEqualTo(PiiKind.ADDRESS)
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_EMAIL)).isEqualTo(PiiKind.EMAIL)
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_PHONE)).isEqualTo(PiiKind.PHONE)
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_URL)).isNull()
  }
}
