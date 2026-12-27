package dev.bongballe.libs.redact

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class PiiEvalTest {

  @Serializable
  private data class PiiEvalCase(val text: String, val expectedKind: String? = null)

  private val detector = RegexPiiEntityDetector()
  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun piiCorpus_achievesHighPrecisionAndRecall(): Unit = runBlocking {
    val raw = requireNotNull(javaClass.classLoader?.getResourceAsStream("evals/pii_cases.json"))
      .bufferedReader(Charsets.UTF_8)
      .use { it.readText() }
    val cases = json.decodeFromString<List<PiiEvalCase>>(raw)

    var tp = 0
    var fp = 0
    var fn = 0
    val unitRect = NormalizedRect(0f, 0f, 1f, 1f)

    for (testCase in cases) {
      val page = DocumentPage(
        pageNumber = 1,
        text = testCase.text,
        textBoxes = listOf(TextBox(text = testCase.text, bounds = unitRect)),
      )
      val detected = detector.detect(page).firstOrNull()?.kind?.name
      val expected = testCase.expectedKind
      when {
        expected != null && detected == expected -> tp++
        expected == null && detected != null -> fp++
        expected != null && detected != expected -> {
          fn++
          if (detected != null) fp++
        }
      }
    }

    val precision = if (tp + fp == 0) 1.0 else tp.toDouble() / (tp + fp)
    val recall = if (tp + fn == 0) 1.0 else tp.toDouble() / (tp + fn)
    assertThat(precision).isAtLeast(0.95)
    assertThat(recall).isAtLeast(0.95)
  }
}
