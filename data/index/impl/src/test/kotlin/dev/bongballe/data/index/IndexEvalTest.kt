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

  @Serializable
  private data class DuplicateAndDossierTruth(
    val expectedExactGroup: List<String>,
    val nonDuplicateBillIds: List<String>,
  )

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

    // 2. Deadlines eval (recall + precision).
    val deadlineTruth = json.decodeFromString<DeadlineGroundTruth>(
      readResource("evals/ground_truth/deadlines.json"),
    )
    val allInsights = insightRepo.observeInsights().first()
    val deadlineInsights = allInsights.filterIsInstance<Insight.Deadline>()
    val extracted = deadlineInsights
      .map { it.documentIds.first().relativePath to it.dueDateIso }
      .toSet()
    val expectedPairs = deadlineTruth.expected.map { it.documentId to it.dueDateIso }.toSet()
    val matched = (extracted intersect expectedPairs).size
    val recall = matched.toDouble() / expectedPairs.size.coerceAtLeast(1)
    val precision = matched.toDouble() / extracted.size.coerceAtLeast(1)
    assertThat(recall).isAtLeast(0.85)
    assertThat(precision).isAtLeast(0.85)
    for (deadline in deadlineInsights) {
      assertThat(deadline.contextSnippet).isNotEmpty()
      assertThat(deadline.title).doesNotContain("Due: ")
    }

    for (forbidden in deadlineTruth.forbidden) {
      assertThat(extracted).doesNotContain(forbidden.documentId to forbidden.dueDateIso)
    }

    // 3. Duplicate ground truth eval (exact group detected, recurring bills kept separate).
    val dupTruth = json.decodeFromString<DuplicateAndDossierTruth>(
      readResource("evals/ground_truth/duplicates_and_dossiers.json"),
    )
    val duplicateGroups = allInsights.filterIsInstance<Insight.Duplicate>().map { it.group }
    assertThat(
      duplicateGroups.any { group ->
        group.members.map { it.id.relativePath }.toSet().containsAll(dupTruth.expectedExactGroup)
      },
    ).isTrue()
    val nonDupBillSet = dupTruth.nonDuplicateBillIds.toSet()
    assertThat(
      duplicateGroups.any { group ->
        group.members.count { it.id.relativePath in nonDupBillSet } >= 2
      },
    ).isFalse()
  }

  @Test
  fun syntheticCorpus_meetsRetrievalFloorInKeywordOnlyMode(): Unit = runBlocking {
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
    val nullEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean) =
        dev.bongballe.data.embedding.EmbedderResolution.Unavailable
      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray = error("Keyword-only mode must not call embed()")
    }
    val indexer = DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = DefaultDocumentExtractor(Dispatchers.Unconfined),
      chunker = TextChunker(),
      embedder = nullEmbedder,
      store = store,
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = Dispatchers.Unconfined,
    )
    val searchRepo = DefaultSearchRepository(store, nullEmbedder, Dispatchers.Unconfined)
    indexer.sync(nowEpochMillis = 1_780_000_000_000L)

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
  }

  @Test
  fun search_skipsDownloadDegradesOnErrorFiltersMinScoreAndPicksStrongerSnippet(): Unit = runBlocking {
    val docId = dev.bongballe.libs.model.DocumentId("Documents/lease.txt")
    val metadata = dev.bongballe.libs.model.DocumentMetadata(
      id = docId,
      displayName = "lease.txt",
      sizeBytes = 128L,
      lastModifiedEpochMillis = 1_000L,
      type = dev.bongballe.libs.model.DocumentType.TEXT,
      extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
      pageCount = 1,
    )
    val kwVec = FloatArray(256).apply { this[1] = 1f }
    val semVec = FloatArray(256).apply { this[0] = 1f }
    store.upsertDocument(
      document = IndexedDocument(metadata = metadata, documentVector = semVec, extractedNumbers = emptySet()),
      chunks = listOf(
        IndexedChunk(
          chunk = dev.bongballe.libs.model.DocumentChunk(
            documentId = docId,
            pageNumber = 1,
            chunkIndex = 0,
            text = "keyword snippet mentions deposit once",
          ),
          vector = kwVec,
        ),
        IndexedChunk(
          chunk = dev.bongballe.libs.model.DocumentChunk(
            documentId = docId,
            pageNumber = 1,
            chunkIndex = 1,
            text = "semantic snippet about rental agreement terms",
          ),
          vector = semVec,
        ),
      ),
    )
    store.writeFingerprint(
      dev.bongballe.libs.model.IndexFingerprint(
        indexVersion = DefaultDocumentIndexer.CURRENT_INDEX_VERSION,
        embedderSignature = "fake_v1",
        embeddingDimension = 256,
      ),
    )

    val allowDownloadArgs = mutableListOf<Boolean>()
    var throwQuotaOnEmbed = false
    val probeEmbedder = object : dev.bongballe.data.embedding.TextEmbedder {
      override suspend fun resolveDescriptor(allowDownload: Boolean): dev.bongballe.data.embedding.EmbedderResolution {
        allowDownloadArgs.add(allowDownload)
        return dev.bongballe.data.embedding.EmbedderResolution.Ready(
          dev.bongballe.data.embedding.EmbedderDescriptor("fake_v1", 256),
        )
      }

      override suspend fun embed(
        text: String,
        task: dev.bongballe.data.embedding.EmbeddingTask,
        title: String?,
      ): FloatArray {
        if (throwQuotaOnEmbed) {
          throw dev.bongballe.data.embedding.EmbeddingQuotaExceededException("quota", 60_000L)
        }
        return FloatArray(256).apply {
          when (text) {
            "unmatched_token_xyz" -> this[2] = 1f
            "weak_match" -> {
              this[0] = 0.6f
              this[2] = 0.8f
            }
            else -> this[0] = 1f
          }
        }
      }
    }

    val searchRepo = DefaultSearchRepository(store, probeEmbedder, Dispatchers.Unconfined)

    // Strong semantic match (cosine=1.0) vs modest keyword hit: must skip download and pick semantic snippet.
    val semanticHits = searchRepo.search("deposit", limit = 5, minScore = 0.25f)
    assertThat(allowDownloadArgs).containsExactly(false)
    assertThat(semanticHits).hasSize(1)
    assertThat(semanticHits.first().snippet).contains("semantic snippet")

    // Quota error must degrade gracefully to BM25 keyword search instead of throwing.
    throwQuotaOnEmbed = true
    val degradedHits = searchRepo.search("deposit", limit = 5, minScore = 0.05f)
    assertThat(degradedHits).hasSize(1)
    assertThat(degradedHits.first().semanticScore).isEqualTo(0f)
    assertThat(degradedHits.first().snippet).contains("keyword snippet")

    // Clear quota fault before verifying normal minScore/unrelated query filtering.
    throwQuotaOnEmbed = false
    assertThat(searchRepo.search("unmatched_token_xyz", limit = 5, minScore = 0.25f)).isEmpty()
    assertThat(searchRepo.search("weak_match", limit = 5, minScore = 0.25f)).hasSize(1)
    assertThat(searchRepo.search("weak_match", limit = 5, minScore = 0.75f)).isEmpty()
  }

  @Test
  fun findKeywordCandidateChunks_prioritizesMultiTermFilenameAndUnicodeCase(): Unit = runBlocking {
    val noiseCount = 525
    for (i in 0 until noiseCount) {
      val id = dev.bongballe.libs.model.DocumentId("Documents/old_invoice_$i.txt")
      val meta = dev.bongballe.libs.model.DocumentMetadata(
        id = id,
        displayName = "old_invoice_$i.txt",
        sizeBytes = 64L,
        lastModifiedEpochMillis = i.toLong(),
        type = dev.bongballe.libs.model.DocumentType.TEXT,
        extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
        pageCount = 1,
      )
      store.upsertDocument(
        document = IndexedDocument(meta, documentVector = null),
        chunks = listOf(
          IndexedChunk(
            chunk = dev.bongballe.libs.model.DocumentChunk(id, 1, 0, "invoice 2026 routine entry $i"),
            vector = null,
          ),
        ),
      )
    }

    val targetId = dev.bongballe.libs.model.DocumentId("Documents/latest_utility.txt")
    val targetMeta = dev.bongballe.libs.model.DocumentMetadata(
      id = targetId,
      displayName = "latest_utility.txt",
      sizeBytes = 64L,
      lastModifiedEpochMillis = 999L,
      type = dev.bongballe.libs.model.DocumentType.TEXT,
      extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
      pageCount = 1,
    )
    store.upsertDocument(
      document = IndexedDocument(targetMeta, documentVector = null),
      chunks = listOf(
        IndexedChunk(
          chunk = dev.bongballe.libs.model.DocumentChunk(targetId, 1, 0, "invoice 2026 electricity statement"),
          vector = null,
        ),
      ),
    )

    val filenameId = dev.bongballe.libs.model.DocumentId("Documents/electricity_bill.txt")
    val filenameMeta = dev.bongballe.libs.model.DocumentMetadata(
      id = filenameId,
      displayName = "electricity_bill.txt",
      sizeBytes = 64L,
      lastModifiedEpochMillis = 998L,
      type = dev.bongballe.libs.model.DocumentType.TEXT,
      extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
      pageCount = 1,
    )
    store.upsertDocument(
      document = IndexedDocument(filenameMeta, documentVector = null),
      chunks = listOf(
        IndexedChunk(
          chunk = dev.bongballe.libs.model.DocumentChunk(filenameId, 1, 0, "monthly meter reading summary"),
          vector = null,
        ),
      ),
    )

    val candidates = store.findKeywordCandidateChunks(
      terms = listOf("invoice", "2026", "electricity"),
      matchingDocIds = setOf(filenameId),
      maxResults = 500,
    )
    val candidatePaths = candidates.map { it.documentId }.toSet()
    assertThat(candidatePaths).containsAtLeast(targetId, filenameId)

    val unicodeSamples = listOf(
      "Documents/de.txt" to ("Fällig im MÄRZ 2027" to "märz"),
      "Documents/fr.txt" to ("ÉCHÉANCE DU PAIEMENT" to "échéance"),
      "Documents/el.txt" to ("ΕΛΛΗΝΙΚΟ ΚΕΙΜΕΝΟ" to "κειμενο"),
    )
    for ((path, pair) in unicodeSamples) {
      val id = dev.bongballe.libs.model.DocumentId(path)
      val meta = dev.bongballe.libs.model.DocumentMetadata(
        id = id,
        displayName = path.substringAfterLast('/'),
        sizeBytes = 64L,
        lastModifiedEpochMillis = 1_000L,
        type = dev.bongballe.libs.model.DocumentType.TEXT,
        extractionStatus = dev.bongballe.libs.model.ExtractionStatus.INDEXED,
        pageCount = 1,
      )
      store.upsertDocument(
        document = IndexedDocument(meta, documentVector = null),
        chunks = listOf(
          IndexedChunk(dev.bongballe.libs.model.DocumentChunk(id, 1, 0, pair.first), vector = null),
        ),
      )
      val matched = store.findKeywordCandidateChunks(listOf(pair.second), emptySet(), maxResults = 10)
      assertThat(matched.map { it.documentId }).containsExactly(id)
    }
  }

  private fun readResource(path: String): String =
    requireNotNull(javaClass.classLoader?.getResourceAsStream(path)) { "Missing resource: $path" }
      .bufferedReader(Charsets.UTF_8)
      .use { it.readText() }
}
