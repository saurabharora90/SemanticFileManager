package dev.bongballe.libs.testing.evals

import dev.bongballe.libs.redact.PiiKind
import kotlinx.serialization.Serializable

@Serializable
data class RetrievalQueryCase(val query: String, val expectedDocIds: List<String>, val kind: String)

@Serializable
data class PiiEvalCase(val text: String, val expectedKind: String? = null)

@Serializable
data class ExpectedDeadline(val documentId: String, val dueDateIso: String)

@Serializable
data class DeadlinesGroundTruth(val expected: List<ExpectedDeadline>, val forbidden: List<ExpectedDeadline>)

@Serializable
data class DuplicatesAndDossiersGroundTruth(
  val expectedExactGroup: List<String>,
  val nonDuplicateBillIds: List<String>,
  val expectedImageDuplicateHighRes: String,
  val expectedImageDuplicateLowRes: String,
  val expectedDistinctImage: String,
  val expectedDossiers: Map<String, String>,
)

data class RetrievalEvalReport(
  val embedderSignature: String,
  val totalQueries: Int,
  val recallAt1: Double,
  val recallAt3: Double,
  val mrr: Double,
  val exactRecallAt3: Double,
  val paraphraseRecallAt3: Double,
  val misses: List<String>,
)

data class KindMetrics(val truePositives: Int, val falsePositives: Int, val falseNegatives: Int) {
  val precision: Double
    get() = if (truePositives + falsePositives ==
      0
    ) {
      1.0
    } else {
      truePositives.toDouble() / (truePositives + falsePositives)
    }
  val recall: Double
    get() = if (truePositives + falseNegatives ==
      0
    ) {
      1.0
    } else {
      truePositives.toDouble() / (truePositives + falseNegatives)
    }
  val f1: Double
    get() = if (precision + recall == 0.0) 0.0 else 2.0 * precision * recall / (precision + recall)
}

data class PiiEvalReport(
  val overall: KindMetrics,
  val perKind: Map<PiiKind, KindMetrics>,
  val falsePositives: List<String>,
  val falseNegatives: List<String>,
)

data class DeadlineEvalReport(
  val precision: Double,
  val recall: Double,
  val forbiddenTriggered: List<String>,
  val missed: List<String>,
)

data class DuplicateEvalReport(
  val exactGroupDetected: Boolean,
  val imageDuplicateDetected: Boolean,
  val imageDuplicateKeptHighRes: Boolean,
  val distinctImageFalsePositive: Boolean,
  val billFalsePositives: Int,
)

data class DossierEvalReport(val accuracy: Double, val misclassified: List<String>)

data class FullEvalReport(
  val retrieval: RetrievalEvalReport,
  val pii: PiiEvalReport,
  val deadlines: DeadlineEvalReport,
  val duplicates: DuplicateEvalReport,
  val dossiers: DossierEvalReport,
) {
  fun formatSummary(): String = buildString {
    appendLine("=== SemanticFileManager Eval Report (${retrieval.embedderSignature}) ===")
    appendLine(
      "Retrieval (${retrieval.totalQueries} queries): " +
        "R@1=${pct(retrieval.recallAt1)} R@3=${pct(retrieval.recallAt3)} " +
        "MRR=${fmt(retrieval.mrr)} ExactR@3=${pct(retrieval.exactRecallAt3)} " +
        "ParaphraseR@3=${pct(retrieval.paraphraseRecallAt3)}",
    )
    appendLine(
      "PII Detection: Precision=${pct(pii.overall.precision)} " +
        "Recall=${pct(pii.overall.recall)} F1=${pct(pii.overall.f1)} " +
        "(FP=${pii.falsePositives.size}, FN=${pii.falseNegatives.size})",
    )
    appendLine(
      "Deadlines: Precision=${pct(deadlines.precision)} Recall=${pct(deadlines.recall)} " +
        "(ForbiddenTriggered=${deadlines.forbiddenTriggered.size}, Missed=${deadlines.missed.size})",
    )
    appendLine(
      "Duplicates: Exact=${duplicates.exactGroupDetected} " +
        "ImageDHash=${duplicates.imageDuplicateDetected} " +
        "KeptHighRes=${duplicates.imageDuplicateKeptHighRes} " +
        "DistinctImgFP=${duplicates.distinctImageFalsePositive} " +
        "BillFPs=${duplicates.billFalsePositives}",
    )
    appendLine(
      "Dossiers: Accuracy=${pct(dossiers.accuracy)} (Misclassified=${dossiers.misclassified.size})",
    )
  }

  private fun pct(v: Double): String = String.format(java.util.Locale.US, "%.1f%%", v * 100.0)
  private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.3f", v)
}
