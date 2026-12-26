package dev.bongballe.libs.testing.evals

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.bongballe.data.embedding.DeterministicHashEmbedder
import dev.bongballe.libs.redact.PiiKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EvalSuiteTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun fullBaselineEvalSuite_meetsQualityThresholds(): Unit = runBlocking {
    val runner = EvalSuiteRunner(
      embedder = DeterministicHashEmbedder(),
      imageFingerprinter = JvmImageFingerprinter(),
      ioContext = Dispatchers.Unconfined,
    )
    val report = runner.runAll(tempFolder.newFolder("eval_run"))
    println(report.formatSummary())

    // Retrieval baseline floors (exact lexical queries must be strong; paraphrase is the benchmark
    // that EmbeddingGemma will push above 0.90+ on device).
    assertWithMessage("Retrieval misses: ${report.retrieval.misses}")
      .that(report.retrieval.exactRecallAt3).isAtLeast(0.90)
    assertWithMessage("Retrieval misses: ${report.retrieval.misses}")
      .that(report.retrieval.mrr).isAtLeast(0.75)

    // Share Clean PII: 100% recall on SSN and credit cards (no leaks), high precision on hard negatives.
    assertWithMessage("PII FN=${report.pii.falseNegatives} FP=${report.pii.falsePositives}")
      .that(report.pii.perKind.getValue(PiiKind.SSN).recall).isEqualTo(1.0)
    assertWithMessage("PII FN=${report.pii.falseNegatives} FP=${report.pii.falsePositives}")
      .that(report.pii.perKind.getValue(PiiKind.CREDIT_CARD).recall).isEqualTo(1.0)
    assertWithMessage("PII FP=${report.pii.falsePositives}")
      .that(report.pii.overall.precision).isAtLeast(0.95)
    assertWithMessage("PII FN=${report.pii.falseNegatives}")
      .that(report.pii.overall.recall).isAtLeast(0.95)

    // Deadlines: zero forbidden dates (DOB, issue/start dates) and high precision/recall.
    assertWithMessage("Forbidden dates triggered: ${report.deadlines.forbiddenTriggered}")
      .that(report.deadlines.forbiddenTriggered).isEmpty()
    assertWithMessage("Missed deadlines: ${report.deadlines.missed}")
      .that(report.deadlines.recall).isAtLeast(0.90)
    assertThat(report.deadlines.precision).isAtLeast(0.90)

    // Duplicates: exact SHA-256, real resized/JPEG-recompressed dHash keeping high-res, 0 bill FPs.
    assertThat(report.duplicates.exactGroupDetected).isTrue()
    assertThat(report.duplicates.imageDuplicateDetected).isTrue()
    assertThat(report.duplicates.imageDuplicateKeptHighRes).isTrue()
    assertThat(report.duplicates.distinctImageFalsePositive).isFalse()
    assertThat(report.duplicates.billFalsePositives).isEqualTo(0)

    // Living Dossiers: high accuracy across files scattered over Documents/Download/WhatsApp/Screenshots.
    assertWithMessage("Misclassified dossiers: ${report.dossiers.misclassified}")
      .that(report.dossiers.accuracy).isAtLeast(0.90)
  }
}
