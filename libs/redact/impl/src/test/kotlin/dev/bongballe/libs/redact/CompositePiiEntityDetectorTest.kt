package dev.bongballe.libs.redact

import android.view.textclassifier.TextClassifier
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test

class CompositePiiEntityDetectorTest {

  private class FakeSystemEntityClassifier(private val classifyFn: (String) -> List<DetectedEntitySpan>) :
    SystemEntityClassifier {
    var invocationCount = 0
      private set

    override fun classify(text: String): List<DetectedEntitySpan> {
      invocationCount++
      return classifyFn(text)
    }
  }

  @Test
  fun compositeDetector_batchesPageIntoSingleCallAndMapsMultiLineStreetAddresses(): Unit = runBlocking {
    val line1 = TextBox(text = "742 Evergreen Terrace", bounds = NormalizedRect(0.1f, 0.1f, 0.8f, 0.15f))
    val line2 = TextBox(text = "Springfield, IL 62704", bounds = NormalizedRect(0.1f, 0.16f, 0.7f, 0.21f))
    val ssnBox = TextBox(text = "SSN: 123-45-6789", bounds = NormalizedRect(0.1f, 0.3f, 0.5f, 0.35f))

    val fakeSystem = FakeSystemEntityClassifier { fullText ->
      val addressText = "742 Evergreen Terrace\nSpringfield, IL 62704"
      val start = fullText.indexOf(addressText)
      listOf(
        DetectedEntitySpan(
          kind = PiiKind.ADDRESS,
          matchedText = addressText,
          startOffset = start,
          endOffset = start + addressText.length,
          confidence = 0.94f,
        ),
      )
    }
    val detector = CompositePiiEntityDetector(
      regexDetector = RegexPiiEntityDetector(),
      systemEntityClassifier = fakeSystem,
      defaultContext = Dispatchers.Unconfined,
    )

    val regions = detector.detect(
      DocumentPage(pageNumber = 1, text = "", textBoxes = listOf(line1, line2, ssnBox)),
    )

    // Single batched IPC call for the entire page (not 3 per-line calls).
    assertThat(fakeSystem.invocationCount).isEqualTo(1)
    // Both lines of the multi-line street address plus the SSN box are redacted.
    assertThat(regions.map { it.bounds to it.kind }).containsExactly(
      ssnBox.bounds to PiiKind.SSN,
      line1.bounds to PiiKind.ADDRESS,
      line2.bounds to PiiKind.ADDRESS,
    )
  }

  @Test
  fun mapEntityType_mapsSupportedTypesAndIgnoresOthers() {
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_ADDRESS)).isEqualTo(PiiKind.ADDRESS)
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_EMAIL)).isEqualTo(PiiKind.EMAIL)
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_PHONE)).isEqualTo(PiiKind.PHONE)
    assertThat(AndroidTextEntityClassifier.mapEntityType(TextClassifier.TYPE_URL)).isNull()
  }
}
