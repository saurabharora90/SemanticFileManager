package dev.bongballe.libs.redact

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class PiiEvalTest {

  @Serializable
  private data class PiiEvalCase(val text: String, val expectedKind: String? = null)

  private val detector = RegexPiiEntityDetector()
  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun piiCorpus_achievesHighPrecisionAndRecallAcrossAllDetectedSpans() {
    val raw = requireNotNull(javaClass.classLoader?.getResourceAsStream("evals/pii_cases.json"))
      .bufferedReader(Charsets.UTF_8)
      .use { it.readText() }
    val cases = json.decodeFromString<List<PiiEvalCase>>(raw)

    var tp = 0
    var fp = 0
    var fn = 0

    for (testCase in cases) {
      val detectedKinds = detector.detectAllPiiSpans(testCase.text).map { it.kind.name }
      val expected = testCase.expectedKind
      if (expected == null) {
        fp += detectedKinds.size
      } else {
        if (expected in detectedKinds) {
          tp++
          fp += detectedKinds.count { it != expected }
        } else {
          fn++
          fp += detectedKinds.size
        }
      }
    }

    val precision = if (tp + fp == 0) 1.0 else tp.toDouble() / (tp + fp)
    val recall = if (tp + fn == 0) 1.0 else tp.toDouble() / (tp + fn)
    assertThat(precision).isAtLeast(0.95)
    assertThat(recall).isAtLeast(0.95)
  }
}
