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
}
