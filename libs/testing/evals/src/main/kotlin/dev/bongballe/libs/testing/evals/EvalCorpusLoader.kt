package dev.bongballe.libs.testing.evals

import java.io.File
import kotlinx.serialization.json.Json

/**
 * Loads the versioned synthetic eval corpus and ground-truth JSON files bundled in
 * `resources/evals/` so the exact same dataset runs on JVM and Android devices.
 */
object EvalCorpusLoader {
  private val json = Json { ignoreUnknownKeys = true }

  fun materializeCorpus(targetStorageRoot: File): List<File> {
    val manifest = readJson<List<String>>("evals/ground_truth/corpus_manifest.json")
    return manifest.map { relativePath ->
      val outFile = File(targetStorageRoot, relativePath)
      outFile.parentFile?.mkdirs()
      val stream = requireNotNull(
        EvalCorpusLoader::class.java.classLoader?.getResourceAsStream("evals/corpus/$relativePath"),
      ) { "Missing eval corpus resource: evals/corpus/$relativePath" }
      stream.use { input ->
        outFile.outputStream().buffered().use { output -> input.copyTo(output) }
      }
      outFile
    }
  }

  fun loadRetrievalQueries(): List<RetrievalQueryCase> =
    readJson("evals/ground_truth/retrieval_queries.json")

  fun loadPiiCases(): List<PiiEvalCase> =
    readJson("evals/ground_truth/pii_cases.json")

  fun loadDeadlinesGroundTruth(): DeadlinesGroundTruth =
    readJson("evals/ground_truth/deadlines.json")

  fun loadDuplicatesAndDossiersGroundTruth(): DuplicatesAndDossiersGroundTruth =
    readJson("evals/ground_truth/duplicates_and_dossiers.json")

  private inline fun <reified T> readJson(resourcePath: String): T {
    val stream = requireNotNull(
      EvalCorpusLoader::class.java.classLoader?.getResourceAsStream(resourcePath),
    ) { "Missing eval ground-truth resource: $resourcePath" }
    val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    return json.decodeFromString(text)
  }
}
