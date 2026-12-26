package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.DHashCalculator
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.ImageFingerprinter
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.Insight
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IndexEvalTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @Serializable
  private data class RetrievalQueryCase(val query: String, val expectedDocIds: List<String>, val kind: String)

  @Serializable
  private data class ExpectedDeadline(val documentId: String, val dueDateIso: String)

  @Serializable
  private data class DeadlinesGroundTruth(val expected: List<ExpectedDeadline>, val forbidden: List<ExpectedDeadline>)

  @Serializable
  private data class DuplicatesGroundTruth(
    val expectedExactGroup: List<String>,
    val nonDuplicateBillIds: List<String>,
    val expectedImageDuplicateHighRes: String,
    val expectedImageDuplicateLowRes: String,
    val expectedDistinctImage: String,
  )

  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun indexCorpusEval_meetsRetrievalDeadlineAndDuplicateThresholds(): Unit = runBlocking {
    val storageRoot = tempFolder.newFolder("storage")
    val trashDir = tempFolder.newFolder("trash")
    val indexDir = tempFolder.newFolder("index")

    materializeCorpus(storageRoot)

    val embedder = TextEmbedder.deterministicHash()
    val fileStorage = FileStorageRepository.create(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      imageFingerprinter = jvmImageFingerprinter(),
      ioContext = Dispatchers.Unconfined,
    )
    val store = FileIndexStore(
      directoryProvider = object : IndexDirectoryProvider {
        override val indexDirectory: File = indexDir
      },
    )
    val duplicateDetector = DuplicateDetector()
    val indexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DocumentExtractor.create(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = embedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = duplicateDetector,
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    val searchRepo = DefaultSearchRepository(store, embedder, Dispatchers.Unconfined)
    val cleanupRepo = DefaultCleanupRepository(store, duplicateDetector, Dispatchers.Unconfined)
    val insightRepo = DefaultInsightRepository(store, Dispatchers.Unconfined)

    indexer.sync(nowEpochMillis = 1_790_000_000_000L)

    // 1. Retrieval eval
    val queries = readJson<List<RetrievalQueryCase>>("evals/ground_truth/retrieval_queries.json")
    var hitsAt1 = 0
    var hitsAt3 = 0
    var exactTotal = 0
    var exactHitsAt3 = 0
    var paraphraseTotal = 0
    var paraphraseHitsAt3 = 0
    var mrrSum = 0.0
    val misses = mutableListOf<String>()

    for (q in queries) {
      val expected = q.expectedDocIds.toSet()
      val ranked = searchRepo.search(q.query, limit = 5, minScore = 0.01f).map { it.documentId.relativePath }.distinct()
      val rank = ranked.indexOfFirst { it in expected }
      if (rank == 0) hitsAt1++
      if (rank in 0..2) hitsAt3++ else misses.add("[${q.kind}] '${q.query}' -> ${ranked.take(3)}")
      if (rank >= 0) mrrSum += 1.0 / (rank + 1)
      if (q.kind == "EXACT") {
        exactTotal++
        if (rank in 0..2) exactHitsAt3++
      } else {
        paraphraseTotal++
        if (rank in 0..2) paraphraseHitsAt3++
      }
    }
    val exactR3 = exactHitsAt3.toDouble() / exactTotal
    val paraphraseR3 = paraphraseHitsAt3.toDouble() / paraphraseTotal
    val mrr = mrrSum / queries.size
    println(
      String.format(
        Locale.US,
        "Retrieval (%s): R@1=%.1f%% R@3=%.1f%% MRR=%.3f ExactR@3=%.1f%% ParaphraseR@3=%.1f%%",
        embedder.modelSignature,
        100.0 * hitsAt1 / queries.size,
        100.0 * hitsAt3 / queries.size,
        mrr,
        100.0 * exactR3,
        100.0 * paraphraseR3,
      ),
    )
    assertWithMessage("Retrieval misses: $misses").that(exactR3).isAtLeast(0.90)
    assertWithMessage("Retrieval misses: $misses").that(mrr).isAtLeast(0.75)

    // 2. Deadlines eval
    val deadlineGt = readJson<DeadlinesGroundTruth>("evals/ground_truth/deadlines.json")
    val actualDeadlines = insightRepo.observeInsights(includeDismissed = true).first()
      .filterIsInstance<Insight.Deadline>()
      .map { it.documentIds.first().relativePath to it.dueDateIso }
      .toSet()
    val expectedPairs = deadlineGt.expected.map { it.documentId to it.dueDateIso }.toSet()
    val forbiddenPairs = deadlineGt.forbidden.map { it.documentId to it.dueDateIso }.toSet()
    val missedDeadlines = expectedPairs.filter { it !in actualDeadlines }
    val forbiddenTriggered = forbiddenPairs.filter { it in actualDeadlines }

    assertWithMessage("Forbidden dates triggered: $forbiddenTriggered").that(forbiddenTriggered).isEmpty()
    assertWithMessage("Missed deadlines: $missedDeadlines").that(missedDeadlines).isEmpty()

    // 3. Duplicates eval (exact SHA-256 + real PNG/JPEG dHash keeping high-res + 0 bill FPs)
    val dupGt = readJson<DuplicatesGroundTruth>("evals/ground_truth/duplicates_and_dossiers.json")
    val groups = cleanupRepo.findDuplicates()

    assertThat(
      groups.any { g ->
        g.kind == DuplicateKind.EXACT &&
          g.members.map { it.id.relativePath }.toSet().containsAll(dupGt.expectedExactGroup)
      },
    ).isTrue()

    val imageGroup = groups.firstOrNull { g ->
      val ids = g.members.map { it.id.relativePath }.toSet()
      dupGt.expectedImageDuplicateHighRes in ids && dupGt.expectedImageDuplicateLowRes in ids
    }
    assertThat(imageGroup).isNotNull()
    assertThat(imageGroup?.suggestedKeepId).isEqualTo(DocumentId(dupGt.expectedImageDuplicateHighRes))
    assertThat(groups.any { dupGt.expectedDistinctImage in it.members.map { m -> m.id.relativePath } }).isFalse()

    val billIds = dupGt.nonDuplicateBillIds.toSet()
    assertThat(groups.count { g -> g.members.count { it.id.relativePath in billIds } >= 2 }).isEqualTo(0)
  }

  private fun materializeCorpus(targetRoot: File) {
    val manifest = readJson<List<String>>("evals/ground_truth/corpus_manifest.json")
    for (rel in manifest) {
      val out = File(targetRoot, rel)
      out.parentFile?.mkdirs()
      val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream("evals/corpus/$rel")) {
        "Missing corpus resource: evals/corpus/$rel"
      }
      stream.use { input -> out.outputStream().buffered().use { output -> input.copyTo(output) } }
    }
  }

  private inline fun <reified T> readJson(path: String): T {
    val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(path)) { "Missing $path" }
    return json.decodeFromString(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
  }

  private fun jvmImageFingerprinter(): ImageFingerprinter = object : ImageFingerprinter {
    override fun fingerprint(file: File): ImageFingerprint? {
      if (!file.isFile) return null
      val source = ImageIO.read(file) ?: return null
      val scaled = BufferedImage(DHashCalculator.GRID_WIDTH, DHashCalculator.GRID_HEIGHT, BufferedImage.TYPE_INT_RGB)
      val g = scaled.createGraphics()
      try {
        g.drawImage(
          source.getScaledInstance(DHashCalculator.GRID_WIDTH, DHashCalculator.GRID_HEIGHT, Image.SCALE_SMOOTH),
          0,
          0,
          null,
        )
      } finally {
        g.dispose()
      }
      val grayscale = IntArray(DHashCalculator.GRID_SIZE)
      var idx = 0
      for (row in 0 until DHashCalculator.GRID_HEIGHT) {
        for (col in 0 until DHashCalculator.GRID_WIDTH) {
          val rgb = scaled.getRGB(col, row)
          grayscale[idx++] =
            (299 * ((rgb shr 16) and 0xFF) + 587 * ((rgb shr 8) and 0xFF) + 114 * (rgb and 0xFF)) / 1000
        }
      }
      return ImageFingerprint(DHashCalculator.computeDHash(grayscale), source.width, source.height)
    }
  }
}
