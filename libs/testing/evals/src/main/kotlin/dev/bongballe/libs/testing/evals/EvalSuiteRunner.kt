package dev.bongballe.libs.testing.evals

import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.DefaultFileStorageRepository
import dev.bongballe.data.files.FileHasher
import dev.bongballe.data.files.ImageFingerprinter
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.SemanticIndexRuntime
import dev.bongballe.libs.extract.DefaultDocumentExtractor
import dev.bongballe.libs.extract.DocxTextExtractor
import dev.bongballe.libs.extract.PdfTextExtractor
import dev.bongballe.libs.extract.PlainTextExtractor
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import dev.bongballe.libs.redact.PiiEntityDetector
import dev.bongballe.libs.redact.PiiKind
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first

/**
 * Pluggable eval harness running the full data pipeline (extraction, chunking, embedding,
 * hybrid search, PII detection, deadlines, duplicates including real image dHash, and dossiers)
 * against the checked-in corpus. Pass any [TextEmbedder] (e.g. `DeterministicHashEmbedder` on JVM
 * or `EmbeddingGemma` on device) to compare retrieval metrics on the exact same dataset.
 */
class EvalSuiteRunner(
  private val embedder: TextEmbedder,
  private val imageFingerprinter: ImageFingerprinter = JvmImageFingerprinter(),
  private val ioContext: CoroutineContext = Dispatchers.IO,
) {

  suspend fun runAll(workingDir: File): FullEvalReport {
    val storageRoot = File(workingDir, "storage").apply { mkdirs() }
    val trashDir = File(workingDir, "trash").apply { mkdirs() }
    val indexDir = File(workingDir, "index").apply { mkdirs() }

    EvalCorpusLoader.materializeCorpus(storageRoot)

    val fileStorage = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = imageFingerprinter,
      ioContext = ioContext,
    )
    val extractor = DefaultDocumentExtractor(
      pdfExtractor = PdfTextExtractor(),
      docxExtractor = DocxTextExtractor(),
      plainTextExtractor = PlainTextExtractor(),
      ioContext = ioContext,
    )
    val runtime = SemanticIndexRuntime.create(
      indexDirectory = indexDir,
      fileStorage = fileStorage,
      extractor = extractor,
      embedder = embedder,
      ioContext = ioContext,
      defaultContext = ioContext,
    )

    runtime.indexer.sync(nowEpochMillis = 1_790_000_000_000L)

    return FullEvalReport(
      retrieval = evaluateRetrieval(runtime),
      pii = evaluatePii(),
      deadlines = evaluateDeadlines(runtime),
      duplicates = evaluateDuplicates(runtime),
      dossiers = evaluateDossiers(runtime),
    )
  }

  private suspend fun evaluateRetrieval(runtime: SemanticIndexRuntime): RetrievalEvalReport {
    val cases = EvalCorpusLoader.loadRetrievalQueries()
    var hitsAt1 = 0
    var hitsAt3 = 0
    var reciprocalRankSum = 0.0
    var exactTotal = 0
    var exactHitsAt3 = 0
    var paraphraseTotal = 0
    var paraphraseHitsAt3 = 0
    val misses = mutableListOf<String>()

    for (case in cases) {
      val expected = case.expectedDocIds.toSet()
      val results = runtime.searchRepository.search(case.query, limit = 5, minScore = 0.01f)
      val rankedDocIds = results.map { it.documentId.relativePath }.distinct()
      val firstRank = rankedDocIds.indexOfFirst { it in expected }

      val hit1 = firstRank == 0
      val hit3 = firstRank in 0..2
      if (hit1) hitsAt1++
      if (hit3) hitsAt3++
      if (firstRank >= 0) reciprocalRankSum += 1.0 / (firstRank + 1)
      if (!hit3) {
        misses.add("[${case.kind}] '${case.query}' -> got ${rankedDocIds.take(3)}, expected $expected")
      }

      if (case.kind == "EXACT") {
        exactTotal++
        if (hit3) exactHitsAt3++
      } else {
        paraphraseTotal++
        if (hit3) paraphraseHitsAt3++
      }
    }

    val n = cases.size.coerceAtLeast(1)
    return RetrievalEvalReport(
      embedderSignature = embedder.modelSignature,
      totalQueries = cases.size,
      recallAt1 = hitsAt1.toDouble() / n,
      recallAt3 = hitsAt3.toDouble() / n,
      mrr = reciprocalRankSum / n,
      exactRecallAt3 = if (exactTotal == 0) 1.0 else exactHitsAt3.toDouble() / exactTotal,
      paraphraseRecallAt3 = if (paraphraseTotal == 0) 1.0 else paraphraseHitsAt3.toDouble() / paraphraseTotal,
      misses = misses,
    )
  }

  private fun evaluatePii(): PiiEvalReport {
    val detector = PiiEntityDetector()
    val cases = EvalCorpusLoader.loadPiiCases()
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

    val perKind = PiiKind.entries.associateWith { kind ->
      KindMetrics(tpByKind.getValue(kind), fpByKind.getValue(kind), fnByKind.getValue(kind))
    }
    val overall = KindMetrics(
      truePositives = tpByKind.values.sum(),
      falsePositives = fpByKind.values.sum(),
      falseNegatives = fnByKind.values.sum(),
    )
    return PiiEvalReport(overall, perKind, falsePositives, falseNegatives)
  }

  private suspend fun evaluateDeadlines(runtime: SemanticIndexRuntime): DeadlineEvalReport {
    val gt = EvalCorpusLoader.loadDeadlinesGroundTruth()
    val actual = runtime.insightRepository.observeInsights(includeDismissed = true).first()
      .filterIsInstance<Insight.Deadline>()
      .map { it.documentIds.first().relativePath to it.dueDateIso }
      .toSet()

    val expectedPairs = gt.expected.map { it.documentId to it.dueDateIso }.toSet()
    val forbiddenPairs = gt.forbidden.map { it.documentId to it.dueDateIso }.toSet()

    val tp = expectedPairs.count { it in actual }
    val missed = expectedPairs.filter { it !in actual }.map { "${it.first} -> ${it.second}" }
    val forbiddenTriggered = forbiddenPairs.filter { it in actual }.map { "${it.first} -> ${it.second}" }

    // Precision considers only documents present in expected/forbidden sets to avoid penalizing copy docs.
    val evaluatedDocs = (expectedPairs + forbiddenPairs).map { it.first }.toSet()
    val actualOnEvaluatedDocs = actual.filter { it.first in evaluatedDocs }
    val precision = if (actualOnEvaluatedDocs.isEmpty()) 1.0 else tp.toDouble() / actualOnEvaluatedDocs.size
    val recall = if (expectedPairs.isEmpty()) 1.0 else tp.toDouble() / expectedPairs.size

    return DeadlineEvalReport(precision, recall, forbiddenTriggered, missed)
  }

  private suspend fun evaluateDuplicates(runtime: SemanticIndexRuntime): DuplicateEvalReport {
    val gt = EvalCorpusLoader.loadDuplicatesAndDossiersGroundTruth()
    val groups = runtime.cleanupRepository.findDuplicates()

    val exactExpected = gt.expectedExactGroup.toSet()
    val exactDetected = groups.any { group ->
      group.kind == DuplicateKind.EXACT &&
        group.members.map { it.id.relativePath }.toSet().containsAll(exactExpected)
    }

    val imageGroup = groups.firstOrNull { group ->
      val ids = group.members.map { it.id.relativePath }.toSet()
      gt.expectedImageDuplicateHighRes in ids && gt.expectedImageDuplicateLowRes in ids
    }
    val imageDetected = imageGroup != null
    val keptHighRes = imageGroup?.suggestedKeepId == DocumentId(gt.expectedImageDuplicateHighRes)
    val distinctImageFp = groups.any { group ->
      gt.expectedDistinctImage in group.members.map { it.id.relativePath }
    }

    val billIds = gt.nonDuplicateBillIds.toSet()
    val billFps = groups.count { group ->
      group.members.count { it.id.relativePath in billIds } >= 2
    }

    return DuplicateEvalReport(
      exactGroupDetected = exactDetected,
      imageDuplicateDetected = imageDetected,
      imageDuplicateKeptHighRes = keptHighRes,
      distinctImageFalsePositive = distinctImageFp,
      billFalsePositives = billFps,
    )
  }

  private suspend fun evaluateDossiers(runtime: SemanticIndexRuntime): DossierEvalReport {
    val gt = EvalCorpusLoader.loadDuplicatesAndDossiersGroundTruth()
    val dossiers = runtime.dossierRepository.observeDossiers().first()
    val docToDossier = HashMap<String, String>()
    for (dossier in dossiers) {
      for (docId in dossier.documentIds) {
        docToDossier[docId.relativePath] = dossier.name
      }
    }

    var correct = 0
    val misclassified = mutableListOf<String>()
    for ((docPath, expectedDossier) in gt.expectedDossiers) {
      val actualDossier = docToDossier[docPath]
      if (actualDossier == expectedDossier) {
        correct++
      } else {
        misclassified.add("$docPath: expected '$expectedDossier', got '$actualDossier'")
      }
    }
    val total = gt.expectedDossiers.size.coerceAtLeast(1)
    return DossierEvalReport(accuracy = correct.toDouble() / total, misclassified = misclassified)
  }
}
