package dev.bongballe.data.llm

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchHit
import dev.bongballe.libs.model.TrashedDocument
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentAskRepositoryTest {

  @Test
  fun ask_parsesA2uiJsonAndMultiCitationBrackets(): Unit = runBlocking {
    val doc1 = metadata("Downloads/lease_2025.pdf", "lease_2025.pdf")
    val doc2 = metadata("Downloads/addendum.pdf", "addendum.pdf")
    val doc3 = metadata("Downloads/unused.pdf", "unused.pdf")

    val fakeLlm = FakeLlmEngine(
      availability = LlmAvailability.Ready("Gemini Nano"),
      onGenerate = {
        """
        ```json
        {
          "answer": "Monthly rent is $2,400 and parking is included [1, 2].",
          "cards": [
            {
              "title": "Lease Terms",
              "summary": "Rent $2,400/mo with parking [1, 2].",
              "highlights": ["Rent: $2,400", "Parking: Included"],
              "citations": [1, 2]
            }
          ]
        }
        ```
        """.trimIndent()
      },
    )

    val repo = DefaultDocumentAskRepository(
      llmEngine = fakeLlm,
      searchRepository = FakeSearchRepository(
        hits = listOf(
          SearchHit(doc1.id, doc1.displayName, pageNumber = 1, snippet = "Monthly rent is $2,400.", score = 0.9f),
          SearchHit(
            doc2.id,
            doc2.displayName,
            pageNumber = 2,
            snippet = "One garage parking spot included.",
            score = 0.85f,
          ),
          SearchHit(doc3.id, doc3.displayName, pageNumber = 1, snippet = "Unrelated maintenance notice.", score = 0.2f),
        ),
      ),
      dossierRepository = FakeDossierRepository(),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    val answer = repo.ask("What is my rent and is parking included?")
    assertThat(answer.isGrounded).isTrue()
    assertThat(answer.errorReason).isNull()
    assertThat(answer.answer).contains("$2,400")
    assertThat(answer.cards).hasSize(1)
    assertThat(answer.cards.first().title).isEqualTo("Lease Terms")
    assertThat(answer.citations.map { it.index }).containsExactly(1, 2).inOrder()
  }

  @Test
  fun ask_truncatesOversizedPromptWithinBudget(): Unit = runBlocking {
    var capturedPrompt = ""
    val hugeSnippet = "A".repeat(4_000)
    val hits = (1..12).map { idx ->
      val meta = metadata("Downloads/doc_$idx.pdf", "doc_$idx.pdf")
      SearchHit(meta.id, meta.displayName, pageNumber = 1, snippet = hugeSnippet, score = 0.9f)
    }

    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerate = { prompt ->
          capturedPrompt = prompt
          "Summary [1]."
        },
      ),
      searchRepository = FakeSearchRepository(hits),
      dossierRepository = FakeDossierRepository(),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    repo.ask("Summarize these documents", maxContextChunks = 12)
    assertThat(capturedPrompt.length).isAtMost(DefaultDocumentAskRepository.MAX_PROMPT_CHARS)
    assertThat(capturedPrompt).contains("## Question")
    assertThat(capturedPrompt).contains("## Sources")
  }

  @Test
  fun ask_surfacesTypedErrorReasonsAndPropagatesCancellation(): Unit = runBlocking {
    val doc = metadata("Downloads/tax_2025.pdf", "tax_2025.pdf")
    val hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "AGI $95,000", score = 0.9f))

    val quotaRepo = createRepo(
      hits = hits,
      onGenerate = { throw LlmQuotaExceededException("Quota hit", retryDelayMillis = 60_000L) },
    )
    assertThat(quotaRepo.ask("What was my AGI?").errorReason).isEqualTo("Quota hit")

    val bgRepo = createRepo(
      hits = hits,
      onGenerate = { throw LlmBackgroundBlockedException("App in background") },
    )
    assertThat(bgRepo.ask("What was my AGI?").errorReason).isEqualTo("App in background")

    val transientRepo = createRepo(
      hits = hits,
      onGenerate = { throw LlmTransientException("AICore busy") },
    )
    assertThat(transientRepo.ask("What was my AGI?").errorReason).isEqualTo("AICore busy")

    val failingRepo = createRepo(
      hits = hits,
      onGenerate = { throw IllegalStateException("Context window exceeded") },
    )
    val failed = failingRepo.ask("What was my AGI?")
    assertThat(failed.isGrounded).isFalse()
    assertThat(failed.errorReason).isEqualTo("Context window exceeded")

    val cancellingRepo = createRepo(
      hits = hits,
      onGenerate = { throw CancellationException("User navigated away") },
    )
    assertThrows(CancellationException::class.java) {
      runBlocking { cancellingRepo.ask("What was my AGI?") }
    }
  }

  @Test
  fun prepareModel_delegatesToEngine(): Unit = runBlocking {
    var prepared = 0
    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Downloadable,
        onPrepare = {
          prepared += 1
          LlmAvailability.Ready("Gemini Nano")
        },
        onGenerate = { "" },
      ),
      searchRepository = FakeSearchRepository(emptyList()),
      dossierRepository = FakeDossierRepository(),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    assertThat(repo.prepareModel()).isEqualTo(LlmAvailability.Ready("Gemini Nano"))
    assertThat(prepared).isEqualTo(1)
  }

  @Test
  fun suggestDossierLabel_propagatesBackgroundAndQuotaExceptions(): Unit = runBlocking {
    val bgRepo = createRepo(
      hits = emptyList(),
      onGenerate = { throw LlmBackgroundBlockedException("Blocked") },
    )
    assertThrows(LlmBackgroundBlockedException::class.java) {
      runBlocking { bgRepo.suggestDossierLabel(listOf("lease.pdf"), listOf("Rent $2,400")) }
    }

    val quotaRepo = createRepo(
      hits = emptyList(),
      onGenerate = { throw LlmQuotaExceededException("Quota", retryDelayMillis = 30_000L) },
    )
    assertThrows(LlmQuotaExceededException::class.java) {
      runBlocking { quotaRepo.suggestDossierLabel(listOf("lease.pdf"), listOf("Rent $2,400")) }
    }
  }

  @Test
  fun compareVersionsAndSuggestDossierLabel_parseModelOutputs(): Unit = runBlocking {
    val prevId = DocumentId("Downloads/lease_2024.txt")
    val latestId = DocumentId("Downloads/lease_2025.txt")

    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerate = { prompt ->
          if (prompt.startsWith("Compare")) {
            """
            Rent increased by $150 per month in the new lease.
            - Monthly rent rose from $2,250 [1] to $2,400 [2].
            - Pet deposit remained $500 [1, 2].
            """.trimIndent()
          } else {
            "\"Apartment Lease\""
          }
        },
      ),
      searchRepository = FakeSearchRepository(emptyList()),
      dossierRepository = FakeDossierRepository(),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(
        pagesByPath = mapOf(
          "lease_2024.txt" to listOf(DocumentPage(1, "Rent $2,250, pet deposit $500")),
          "lease_2025.txt" to listOf(DocumentPage(1, "Rent $2,400, pet deposit $500")),
        ),
      ),
      ioContext = Dispatchers.Unconfined,
    )

    val comparison = repo.compareVersions(prevId, latestId)
    assertThat(comparison.errorReason).isNull()
    assertThat(comparison.summary).contains("$150")
    assertThat(comparison.keyChanges).hasSize(2)

    val label = repo.suggestDossierLabel(
      documentTitles = listOf("lease_2024.txt", "lease_2025.txt"),
      excerpts = listOf("Monthly rent $2,400"),
    )
    assertThat(label).isEqualTo("Apartment Lease")
  }

  @Test
  fun suggestDossierLabel_omitsOpaqueFilenamesAndRejectsGenericOrNoneLabels(): Unit = runBlocking {
    val capturedPrompts = mutableListOf<String>()
    var nextOutput = "Photos and Notes"
    val repo = createRepo(
      hits = emptyList(),
      onGenerate = { prompt ->
        capturedPrompts.add(prompt)
        nextOutput
      },
    )

    // Opaque-only titles with no excerpts skip the LLM completely.
    assertThat(
      repo.suggestDossierLabel(
        documentTitles = listOf("IMG-20260101-WA0014.jpg", "STK-20260102-WA0002.webp"),
        excerpts = emptyList(),
      ),
    ).isNull()
    assertThat(capturedPrompts).isEmpty()

    // Generic labels and NONE are rejected; opaque filenames are omitted from the prompt.
    val rejectedOutputs = listOf(
      "NONE",
      "Photos",
      "Photos and Notes",
      "Project Files",
      "Personal Documents",
      "SnapchatMedia",
    )
    for (rejected in rejectedOutputs) {
      nextOutput = rejected
      val result = repo.suggestDossierLabel(
        documentTitles = listOf("IMG-20260101-WA0014.jpg", "budget_2026.pdf"),
        excerpts = listOf("Annual summary excerpt"),
      )
      assertThat(result).isNull()
    }
    assertThat(capturedPrompts.first()).doesNotContain("IMG-20260101-WA0014.jpg")
    assertThat(capturedPrompts.first()).contains("budget_2026.pdf")

    // Specific labels containing a generic noun are still accepted.
    nextOutput = "Finance Records"
    assertThat(
      repo.suggestDossierLabel(
        documentTitles = listOf("ledger_2026.pdf"),
        excerpts = listOf("Quarterly balance sheet"),
      ),
    ).isEqualTo("Finance Records")
  }

  @Test
  fun ask_marksUngroundedWhenNoValidCitationsMatch(): Unit = runBlocking {
    val doc = metadata("Downloads/lease_2025.pdf", "lease_2025.pdf")
    val hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Monthly rent $2,400", score = 0.9f))
    val repo = createRepo(
      hits = hits,
      onGenerate = { "Hallucinated answer citing nonexistent source [99]." },
    )

    val answer = repo.ask("What is my rent?")
    assertThat(answer.isGrounded).isFalse()
    assertThat(answer.citations).hasSize(1)
  }

  private fun createRepo(
    hits: List<SearchHit>,
    onGenerate: (String) -> String,
  ): DefaultDocumentAskRepository = DefaultDocumentAskRepository(
    llmEngine = FakeLlmEngine(
      availability = LlmAvailability.Ready("Gemini Nano"),
      onGenerate = onGenerate,
    ),
    searchRepository = FakeSearchRepository(hits),
    dossierRepository = FakeDossierRepository(),
    fileStorage = FakeFileStorageRepository(),
    documentExtractor = FakeDocumentExtractor(),
    ioContext = Dispatchers.Unconfined,
  )

  private fun metadata(path: String, displayName: String): DocumentMetadata =
    DocumentMetadata(
      id = DocumentId(path),
      displayName = displayName,
      type = DocumentType.PDF,
      sizeBytes = 2048L,
      lastModifiedEpochMillis = 1_750_000_000_000L,
    )

  private class FakeLlmEngine(
    private val availability: LlmAvailability,
    private val onPrepare: () -> LlmAvailability = { availability },
    private val onGenerate: (String) -> String,
  ) : LlmEngine {
    override suspend fun checkAvailability(): LlmAvailability = availability
    override suspend fun prepareModel(): LlmAvailability = onPrepare()
    override suspend fun generate(prompt: String, maxOutputTokens: Int): String = onGenerate(prompt)
    override fun close() = Unit
  }

  private class FakeSearchRepository(private val hits: List<SearchHit>) : SearchRepository {
    override suspend fun instantSearch(query: String, limit: Int): List<DocumentMetadata> = emptyList()
    override suspend fun search(query: String, limit: Int, minScore: Float): List<SearchHit> = hits.take(limit)
  }

  private class FakeDossierRepository : DossierRepository {
    override fun observeDossiers(): Flow<List<Dossier>> = flowOf(emptyList())
    override suspend fun renameDossier(id: String, newName: String) = Unit
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier = error("Unused")
    override suspend fun createDossier(name: String, documentIds: List<DocumentId>): Dossier = error("Unused")
    override suspend fun addDocumentToDossier(dossierId: String, documentId: DocumentId) = Unit
    override suspend fun removeDocumentFromDossier(dossierId: String, documentId: DocumentId) = Unit
    override suspend fun getLabelContext(
      documentIds: List<DocumentId>,
      maxDocs: Int,
      maxCharsPerDoc: Int,
    ): dev.bongballe.data.index.DossierLabelContext =
      dev.bongballe.data.index.DossierLabelContext(emptyList(), emptyList())
    override suspend fun applyEnrichedLabel(id: String, suggestedName: String): Boolean = false
    override suspend fun markEnrichmentAttempted(id: String) = Unit
  }

  private class FakeFileStorageRepository : FileStorageRepository {
    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = File("/tmp", id.relativePath)
    override suspend fun computeSha256(id: DocumentId): String = "0"
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument = error("Unused")
    override suspend fun restoreDocument(id: DocumentId): Boolean = false
    override suspend fun listTrashedDocuments(): List<TrashedDocument> = emptyList()
    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int = 0
    override suspend fun listDirectory(directory: File): List<File> = emptyList()
    override suspend fun renameFile(file: File, newName: String): File? = file
    override suspend fun moveFile(file: File, targetDirectory: File): File? = file
    override suspend fun copyFile(file: File, targetDirectory: File): File? = file
  }

  private class FakeDocumentExtractor(private val pagesByPath: Map<String, List<DocumentPage>> = emptyMap()) :
    DocumentExtractor {
    override suspend fun pageCount(file: File, type: DocumentType): Int = pagesByPath[file.name]?.size ?: 0
    override suspend fun extractPages(
      file: File,
      type: DocumentType,
      pageRange: IntRange?,
      ocrEnabled: Boolean,
    ): List<DocumentPage> = pagesByPath[file.name].orEmpty()
    override suspend fun extractPageLayoutForRedaction(
      file: File,
      type: DocumentType,
      pageNumber: Int,
    ): DocumentPage? = pagesByPath[file.name]?.firstOrNull { it.pageNumber == pageNumber }
  }
}
