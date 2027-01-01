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
      ioContext = Dispatchers.Unconfined,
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

  @Test
  fun wordLevelTextBoxes_detectsMultiTokenRegexAndAddressAndPreservesDistinctKinds(): Unit = runBlocking {
    // Line 1: word-level boxes for "742 Evergreen Terrace"
    val w1 = TextBox("742", NormalizedRect(0.10f, 0.10f, 0.18f, 0.14f))
    val w2 = TextBox("Evergreen", NormalizedRect(0.20f, 0.10f, 0.42f, 0.14f))
    val w3 = TextBox("Terrace", NormalizedRect(0.44f, 0.10f, 0.62f, 0.14f))
    // Line 2: word-level boxes for "Springfield, IL 62704"
    val w4 = TextBox("Springfield,", NormalizedRect(0.10f, 0.16f, 0.34f, 0.20f))
    val w5 = TextBox("IL", NormalizedRect(0.36f, 0.16f, 0.42f, 0.20f))
    val w6 = TextBox("62704", NormalizedRect(0.44f, 0.16f, 0.58f, 0.20f))
    // Line 3: multi-token credit card across 4 word boxes
    val c1 = TextBox("4111", NormalizedRect(0.10f, 0.30f, 0.20f, 0.34f))
    val c2 = TextBox("1111", NormalizedRect(0.22f, 0.30f, 0.32f, 0.34f))
    val c3 = TextBox("1111", NormalizedRect(0.34f, 0.30f, 0.44f, 0.34f))
    val c4 = TextBox("1111", NormalizedRect(0.46f, 0.30f, 0.56f, 0.34f))
    // Line 4: multi-token phone + account number
    val p1 = TextBox("(555)", NormalizedRect(0.10f, 0.40f, 0.22f, 0.44f))
    val p2 = TextBox("123-4567", NormalizedRect(0.24f, 0.40f, 0.44f, 0.44f))
    val a1 = TextBox("Account", NormalizedRect(0.10f, 0.50f, 0.26f, 0.54f))
    val a2 = TextBox("#", NormalizedRect(0.28f, 0.50f, 0.31f, 0.54f))
    val a3 = TextBox("1234567890", NormalizedRect(0.33f, 0.50f, 0.58f, 0.54f))

    var capturedBatchedText = ""
    val fakeSystem = FakeSystemEntityClassifier { fullText ->
      capturedBatchedText = fullText
      val addr = "742 Evergreen Terrace\nSpringfield, IL 62704"
      val addrStart = fullText.indexOf(addr)
      val phoneStart = fullText.indexOf("(555) 123-4567")
      buildList {
        if (addrStart >= 0) {
          add(DetectedEntitySpan(PiiKind.ADDRESS, addr, addrStart, addrStart + addr.length, 0.95f))
        }
        // Also emit ADDRESS on phone box to verify a distinct kind isn't blocked by regex match.
        if (phoneStart >= 0) {
          add(DetectedEntitySpan(PiiKind.ADDRESS, "(555)", phoneStart, phoneStart + 5, 0.91f))
        }
      }
    }

    val detector = CompositePiiEntityDetector(
      regexDetector = RegexPiiEntityDetector(),
      systemEntityClassifier = fakeSystem,
      ioContext = Dispatchers.Unconfined,
    )

    val allBoxes = listOf(w1, w2, w3, w4, w5, w6, c1, c2, c3, c4, p1, p2, a1, a2, a3)
    val regions = detector.detect(DocumentPage(pageNumber = 1, text = "", textBoxes = allBoxes))

    assertThat(capturedBatchedText).contains("742 Evergreen Terrace\nSpringfield, IL 62704")
    assertThat(capturedBatchedText).contains("4111 1111 1111 1111")
    assertThat(capturedBatchedText).contains("(555) 123-4567")
    assertThat(capturedBatchedText).contains("Account # 1234567890")

    // Each box bounds must appear at most once (regex PHONE wins over overlapping system ADDRESS on p1).
    assertThat(regions.map { it.bounds }).containsNoDuplicates()
    assertThat(regions.first { it.bounds == p1.bounds }.kind).isEqualTo(PiiKind.PHONE)

    val pairs = regions.map { it.bounds to it.kind }
    assertThat(pairs).containsAtLeast(
      w1.bounds to PiiKind.ADDRESS,
      w2.bounds to PiiKind.ADDRESS,
      w3.bounds to PiiKind.ADDRESS,
      w4.bounds to PiiKind.ADDRESS,
      w5.bounds to PiiKind.ADDRESS,
      w6.bounds to PiiKind.ADDRESS,
      c1.bounds to PiiKind.CREDIT_CARD,
      c2.bounds to PiiKind.CREDIT_CARD,
      c3.bounds to PiiKind.CREDIT_CARD,
      c4.bounds to PiiKind.CREDIT_CARD,
      p1.bounds to PiiKind.PHONE,
      p2.bounds to PiiKind.PHONE,
      a1.bounds to PiiKind.ACCOUNT_OR_ROUTING,
      a2.bounds to PiiKind.ACCOUNT_OR_ROUTING,
      a3.bounds to PiiKind.ACCOUNT_OR_ROUTING,
    )

    val byBounds = regions.associateBy { it.bounds }
    val addressGroupIds = listOf(w1, w2, w3, w4, w5, w6).map { byBounds.getValue(it.bounds).groupId }
    assertThat(addressGroupIds.distinct()).hasSize(1)
    assertThat(addressGroupIds.first()).isNotNull()

    val cardGroupIds = listOf(c1, c2, c3, c4).map { byBounds.getValue(it.bounds).groupId }
    assertThat(cardGroupIds.distinct()).hasSize(1)
    assertThat(cardGroupIds.first()).isNotNull()

    val phoneGroupIds = listOf(p1, p2).map { byBounds.getValue(it.bounds).groupId }
    assertThat(phoneGroupIds.distinct()).hasSize(1)
    assertThat(phoneGroupIds.first()).isNotNull()

    val accountGroupIds = listOf(a1, a2, a3).map { byBounds.getValue(it.bounds).groupId }
    assertThat(accountGroupIds.distinct()).hasSize(1)
    assertThat(accountGroupIds.first()).isNotNull()
  }
}
