package dev.bongballe.libs.redact

import com.google.common.truth.Truth.assertWithMessage
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class PiiEvalTest {

  @Serializable
  private data class PiiEvalCase(val text: String, val expectedKind: String? = null)

  private val detector: PiiEntityDetector = RegexPiiEntityDetector()

  @Test
  fun piiCorpusEval_meetsPrecisionAndRecallThresholds() {
    val stream = requireNotNull(
      javaClass.classLoader?.getResourceAsStream("evals/pii_cases.json"),
    ) { "Missing eval fixture: evals/pii_cases.json" }
    val cases = Json.decodeFromString<List<PiiEvalCase>>(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })

    val tpByKind = PiiKind.entries.associateWith { 0 }.toMutableMap()
    val fpByKind = PiiKind.entries.associateWith { 0 }.toMutableMap()
    val fnByKind = PiiKind.entries.associateWith { 0 }.toMutableMap()
    val falsePositives = mutableListOf<String>()
    val falseNegatives = mutableListOf<String>()

    for (case in cases) {
      val page = DocumentPage(
        pageNumber = 1,
        text = case.text,
        textBoxes = listOf(TextBox(case.text, NormalizedRect(0.1f, 0.1f, 0.9f, 0.2f))),
      )
      val predicted = detector.detect(page).firstOrNull()?.kind
      val expected = case.expectedKind?.let(PiiKind::valueOf)

      when {
        expected != null && predicted == expected -> tpByKind[expected] = tpByKind.getValue(expected) + 1
        expected != null && predicted == null -> {
          fnByKind[expected] = fnByKind.getValue(expected) + 1
          falseNegatives.add("Expected $expected for '${case.text}', got null")
        }
        expected == null && predicted != null -> {
          fpByKind[predicted] = fpByKind.getValue(predicted) + 1
          falsePositives.add("Expected null for '${case.text}', got $predicted")
        }
        expected != null && predicted != null -> {
          fnByKind[expected] = fnByKind.getValue(expected) + 1
          fpByKind[predicted] = fpByKind.getValue(predicted) + 1
          falseNegatives.add("Expected $expected for '${case.text}', got $predicted")
          falsePositives.add("Wrong kind $predicted for '${case.text}' (expected $expected)")
        }
      }
    }

    val totalTp = tpByKind.values.sum()
    val totalFp = fpByKind.values.sum()
    val totalFn = fnByKind.values.sum()
    val precision = if (totalTp + totalFp == 0) 1.0 else totalTp.toDouble() / (totalTp + totalFp)
    val recall = if (totalTp + totalFn == 0) 1.0 else totalTp.toDouble() / (totalTp + totalFn)

    val ssnRecall = tpByKind.getValue(PiiKind.SSN).toDouble() /
      (tpByKind.getValue(PiiKind.SSN) + fnByKind.getValue(PiiKind.SSN))
    val ccRecall = tpByKind.getValue(PiiKind.CREDIT_CARD).toDouble() /
      (tpByKind.getValue(PiiKind.CREDIT_CARD) + fnByKind.getValue(PiiKind.CREDIT_CARD))

    assertWithMessage("SSN FN=$falseNegatives").that(ssnRecall).isEqualTo(1.0)
    assertWithMessage("CC FN=$falseNegatives").that(ccRecall).isEqualTo(1.0)
    assertWithMessage("PII FP=$falsePositives").that(precision).isAtLeast(0.95)
    assertWithMessage("PII FN=$falseNegatives").that(recall).isAtLeast(0.95)
  }
}
