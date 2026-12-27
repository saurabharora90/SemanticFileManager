package dev.bongballe.data.index

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.DeterministicHashEmbedder
import dev.bongballe.data.files.DefaultFileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.ImageFingerprinter
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.libs.extract.DefaultDocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.bongballe.libs.model.Insight
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * End-to-end ObjectBox HNSW retrieval and deadline eval against the checked-in synthetic corpus.
 */
class IndexEvalTest {

  @Serializable
  private data class RetrievalQueryCase(
    val query: String,
    val expectedDocIds: List<String>,
    val kind: String = "EXACT",
  )

  @Serializable
  private data class DeadlineGroundTruth(
    val expected: List<ExpectedDeadline>,
    val forbidden: List<ForbiddenDeadline> = emptyList(),
  )

  @Serializable
  private data class ExpectedDeadline(val documentId: String, val dueDateIso: String)

  @Serializable
  private data class ForbiddenDeadline(val documentId: String, val dueDateIso: String)

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val json = Json { ignoreUnknownKeys = true }
  private lateinit var store: ObjectBoxIndexStore
  private lateinit var storageRoot: File

  @Before
  fun setUp() {
    storageRoot = tempFolder.newFolder("eval_storage")
    store = ObjectBoxIndexStore(tempFolder.newFolder("eval_objectbox"))
  }

  @After
  fun tearDown() {
    store.close()
  }

  @Test
  fun syntheticCorpus_meetsRetrievalAndDeadlineQualityFloorsWithObjectBoxHnsw(): Unit = runBlocking {
    val files = json.decodeFromString<List<String>>(readResource("evals/ground_truth/corpus_manifest.json"))
    for (relativePath in files) {
      val target = File(storageRoot, relativePath)
      target.parentFile?.mkdirs()
      val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream("evals/corpus/$relativePath")) {
        "Missing corpus fixture: $relativePath"
      }
      stream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
    }

    val fileStorage = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = File(storageRoot, ".semantic_file_manager_trash")
      },
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
    )
    val embedder = DeterministicHashEmbedder()
    val indexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = embedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    val searchRepo = DefaultSearchRepository(store, embedder, Dispatchers.Unconfined)
    val insightRepo = DefaultInsightRepository(store, Dispatchers.Unconfined)

    indexer.sync(nowEpochMillis = 1_780_000_000_000L)

    // 1. Retrieval eval via ObjectBox HNSW + BM25.
    val queries = json.decodeFromString<List<RetrievalQueryCase>>(
      readResource("evals/ground_truth/retrieval_queries.json"),
    )
    val exactQueries = queries.filter { it.kind.equals("EXACT", ignoreCase = true) }
    var exactHitsAt3 = 0
    for (q in exactQueries) {
      val top3 = searchRepo.search(q.query, limit = 3).map { it.documentId.relativePath }.toSet()
      if (q.expectedDocIds.any { it in top3 }) exactHitsAt3++
    }
    val exactRecallAt3 = exactHitsAt3.toDouble() / exactQueries.size.coerceAtLeast(1)
    assertThat(exactRecallAt3).isAtLeast(0.85)

    // 2. Deadlines eval.
    val deadlineTruth = json.decodeFromString<DeadlineGroundTruth>(
      readResource("evals/ground_truth/deadlines.json"),
    )
    val extracted = insightRepo.observeInsights().first()
      .filterIsInstance<Insight.Deadline>()
      .map { it.documentIds.first().relativePath to it.dueDateIso }
      .toSet()
    val expectedPairs = deadlineTruth.expected.map { it.documentId to it.dueDateIso }.toSet()
    val matched = (extracted intersect expectedPairs).size
    val recall = matched.toDouble() / expectedPairs.size.coerceAtLeast(1)
    assertThat(recall).isAtLeast(0.85)

    for (forbidden in deadlineTruth.forbidden) {
      assertThat(extracted).doesNotContain(forbidden.documentId to forbidden.dueDateIso)
    }
  }

  private fun readResource(path: String): String =
    requireNotNull(javaClass.classLoader?.getResourceAsStream(path)) { "Missing resource: $path" }
      .bufferedReader(Charsets.UTF_8)
      .use { it.readText() }
}
