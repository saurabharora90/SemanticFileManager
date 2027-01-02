package dev.bongballe.data.llm

import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.OcrUnavailableException
import dev.bongballe.libs.model.A2uiAction
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.A2uiComparisonRow
import dev.bongballe.libs.model.A2uiTimelineItem
import dev.bongballe.libs.model.AskUiResponse
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchHit
import dev.bongballe.libs.model.TrashedDocument
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    val answer = repo.ask("What is my rent and is parking included?")
    assertThat(answer.isGrounded).isTrue()
    assertThat(answer.errorReason).isNull()
    assertThat(answer.answer).contains("$2,400")
    assertThat(answer.cards).hasSize(1)
    val summaryCard = answer.cards.first() as A2uiCard.Summary
    assertThat(summaryCard.title).isEqualTo("Lease Terms")
    assertThat(summaryCard.highlights).containsExactly("Rent: $2,400", "Parking: Included").inOrder()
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

    val transientRepo = createRepo(
      hits = emptyList(),
      onGenerate = { throw LlmTransientException("AICore busy") },
    )
    assertThrows(LlmTransientException::class.java) {
      runBlocking { transientRepo.suggestDossierLabel(listOf("lease.pdf"), listOf("Rent $2,400")) }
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

  @Test
  fun ask_forwardsDossierScopeAndExactLimitToSearchRepository(): Unit = runBlocking {
    val doc = metadata("Downloads/lease_2025.pdf", "lease_2025.pdf")
    val searchRepo = FakeSearchRepository(
      hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Rent $2,400.", score = 0.9f)),
    )
    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerate = { "Rent is $2,400 [1]." },
      ),
      searchRepository = searchRepo,
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    repo.ask(question = "What is my rent?", dossierId = "dos-apt", maxContextChunks = 4)
    assertThat(searchRepo.lastDossierId).isEqualTo("dos-apt")
    assertThat(searchRepo.lastLimit).isEqualTo(4)
  }

  @Test
  fun ask_prefersStructuredOutputAndSynthesizesGroundedActions(): Unit = runBlocking {
    val lease2025 = metadata("Downloads/lease_2025.pdf", "lease_2025.pdf")
    val lease2026 = metadata("Downloads/lease_2026.pdf", "lease_2026.pdf")
    val file2025 = File.createTempFile("lease_2025", ".pdf").apply {
      setLastModified(1_700_000_000_000L)
      deleteOnExit()
    }
    val file2026 = File.createTempFile("lease_2026", ".pdf").apply {
      setLastModified(1_750_000_000_000L)
      deleteOnExit()
    }
    var fallbackCalls = 0
    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerateStructuredAsk = {
          StructuredAskResult.Success(
            AskUiResponse(
              answer = "Your rent rose from $2,250 to $2,400 and renewal is due Nov 15, 2026 [1, 2].",
              cards = listOf(
                A2uiCard.FactCallout(
                  title = "Monthly rent",
                  value = "$2,400",
                  subtitle = "Effective Jan 1, 2027",
                  citations = listOf(2, 99),
                ),
                A2uiCard.Timeline(
                  title = "Renewal dates",
                  items = listOf(
                    A2uiTimelineItem(
                      dateLabel = "Nov 15, 2026",
                      title = "Sign renewal",
                      isoDate = "2026-11-15",
                    ),
                  ),
                  citations = listOf(2),
                ),
                A2uiCard.ComparisonTable(
                  title = "Lease changes",
                  columnA = "2025",
                  columnB = "2026",
                  rows = listOf(A2uiComparisonRow("Rent", "$2,250", "$2,400")),
                  // Deliberately cite newer file first to verify chronological ordering by lastModified.
                  citations = listOf(2, 1),
                ),
              ),
            ),
          )
        },
        onGenerate = {
          fallbackCalls += 1
          error("Should not fall back when structured output succeeds")
        },
      ),
      searchRepository = FakeSearchRepository(
        hits = listOf(
          SearchHit(lease2025.id, lease2025.displayName, pageNumber = 1, snippet = "Rent $2,250.", score = 0.8f),
          SearchHit(lease2026.id, lease2026.displayName, pageNumber = 2, snippet = "Rent $2,400.", score = 0.9f),
        ),
      ),
      fileStorage = FakeFileStorageRepository(
        filesById = mapOf(lease2025.id to file2025, lease2026.id to file2026),
      ),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    val answer = repo.ask("How did my lease change and when is renewal due?")
    assertThat(fallbackCalls).isEqualTo(0)
    assertThat(answer.isGrounded).isTrue()
    assertThat(answer.cards).hasSize(3)

    val fact = answer.cards[0] as A2uiCard.FactCallout
    assertThat(fact.citations).containsExactly(2)
    assertThat(fact.actions).containsExactly(
      A2uiAction.RedactAndShare(documentId = lease2026.id, label = "Share clean"),
    )

    val timeline = answer.cards[1] as A2uiCard.Timeline
    assertThat(timeline.actions).containsExactly(
      A2uiAction.AddDeadlineReminder(
        title = "Sign renewal",
        dueDateIso = "2026-11-15",
        documentId = lease2026.id,
        label = "Add to calendar",
      ),
      A2uiAction.RedactAndShare(documentId = lease2026.id, label = "Share clean"),
    ).inOrder()

    val comparison = answer.cards[2] as A2uiCard.ComparisonTable
    assertThat(comparison.actions).containsExactly(
      A2uiAction.CompareDocuments(
        previousDocumentId = lease2025.id,
        latestDocumentId = lease2026.id,
        label = "Compare versions",
      ),
    )
  }

  @Test
  fun ask_whenStructuredOutputFails_skipsJsonFallbackAndRunsPlainTextOnce(): Unit = runBlocking {
    val doc = metadata("Downloads/lease_2026.pdf", "lease_2026.pdf")
    val prompts = mutableListOf<String>()
    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerateStructuredAsk = { StructuredAskResult.Failed },
        onGenerate = { prompt ->
          prompts.add(prompt)
          "Your lease ends Nov 15 [1]."
        },
      ),
      searchRepository = FakeSearchRepository(
        hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Ends Nov 15.", score = 0.9f)),
      ),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    val answer = repo.ask("When does my lease end?")
    assertThat(prompts).hasSize(1)
    assertThat(prompts.single()).contains("Do NOT output JSON")
    assertThat(answer.answer).isEqualTo("Your lease ends Nov 15 [1].")
    assertThat(answer.isGrounded).isTrue()
  }

  @Test
  fun ask_fallsBackToJsonParsingForTimelineComparisonAndDegradedSummary(): Unit = runBlocking {
    val doc1 = metadata("Downloads/lease_2025.txt", "lease_2025.txt")
    val doc2 = metadata("Downloads/lease_2026.txt", "lease_2026.txt")
    var capturedPrompt = ""
    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerateStructuredAsk = { StructuredAskResult.Unsupported },
        onGenerate = { prompt ->
          capturedPrompt = prompt
          """
          ```JSON
          {
            "answer": "Lease details found [1, 2].",
            "cards": [
              {
                "kind": "timeline",
                "title": "Renewal dates",
                "items": [{"label": "Nov 15, 2026", "value": "Sign renewal", "extra": "2026-11-15"}],
                "citations": [2]
              },
              {
                "kind": "comparison",
                "title": "Rent changes",
                "secondaryText": "2025",
                "tertiaryText": "2026",
                "items": [{"label": "Rent", "value": "$2,250", "extra": "$2,400"}],
                "citations": [1, 2]
              },
              {
                "kind": "timeline",
                "title": "Notes fallback",
                "primaryText": "No exact deadline provided.",
                "citations": [1]
              },
              {
                "kind": "comparison",
                "title": "Comparison fallback",
                "summary": "Both leases include parking.",
                "citations": [1]
              }
            ]
          }
          ```
          """.trimIndent()
        },
      ),
      searchRepository = FakeSearchRepository(
        hits = listOf(
          SearchHit(doc1.id, doc1.displayName, pageNumber = 1, snippet = "Rent $2,250.", score = 0.8f),
          SearchHit(doc2.id, doc2.displayName, pageNumber = 1, snippet = "Rent $2,400.", score = 0.9f),
        ),
      ),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    val answer = repo.ask("Tell me about my leases")
    assertThat(capturedPrompt).contains("primaryText")
    assertThat(capturedPrompt).contains("secondaryText")
    assertThat(capturedPrompt).contains("tertiaryText")
    assertThat(capturedPrompt).contains("items")
    assertThat(answer.cards).hasSize(4)
    assertThat(answer.cards[0]).isInstanceOf(A2uiCard.Timeline::class.java)
    assertThat(answer.cards[1]).isInstanceOf(A2uiCard.ComparisonTable::class.java)
    val degradedTimeline = answer.cards[2] as A2uiCard.Summary
    assertThat(degradedTimeline.summary).isEqualTo("No exact deadline provided.")
    val degradedComparison = answer.cards[3] as A2uiCard.Summary
    assertThat(degradedComparison.summary).isEqualTo("Both leases include parking.")
  }

  @Test
  fun ask_doesNotSynthesizeSingleDocActionsWhenCardHasNoCitationAcrossMultipleHits(): Unit = runBlocking {
    val doc1 = metadata("Downloads/a.pdf", "a.pdf")
    val doc2 = metadata("Downloads/b.pdf", "b.pdf")
    val doc3 = metadata("Downloads/c.pdf", "c.pdf")
    val repo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerateStructuredAsk = {
          StructuredAskResult.Success(
            AskUiResponse(
              answer = "General answer.",
              cards = listOf(
                A2uiCard.FactCallout(title = "Total", value = "$500", citations = emptyList()),
                A2uiCard.Timeline(
                  title = "Due",
                  items = listOf(A2uiTimelineItem("May 1", "Pay", isoDate = "2027-05-01")),
                  citations = emptyList(),
                ),
                A2uiCard.ComparisonTable(
                  title = "Compare",
                  columnA = "Old",
                  columnB = "New",
                  rows = listOf(A2uiComparisonRow("Fee", "$10", "$20")),
                  citations = emptyList(),
                ),
              ),
            ),
          )
        },
        onGenerate = { "" },
      ),
      searchRepository = FakeSearchRepository(
        hits = listOf(
          SearchHit(doc1.id, doc1.displayName, pageNumber = 1, snippet = "A", score = 0.9f),
          SearchHit(doc2.id, doc2.displayName, pageNumber = 1, snippet = "B", score = 0.8f),
          SearchHit(doc3.id, doc3.displayName, pageNumber = 1, snippet = "C", score = 0.7f),
        ),
      ),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )

    val answer = repo.ask("What is the total?")
    assertThat(answer.cards).hasSize(3)
    answer.cards.forEach { card ->
      assertThat(card.actions).isEmpty()
    }
  }

  @Test
  fun ask_retriesPlainTextOnBlankFallbackAndUsesFallbackForTitlelessBlankSummary(): Unit = runBlocking {
    val doc = metadata("Downloads/lease_2026.pdf", "lease_2026.pdf")
    var generateCalls = 0
    val blankRepo = createRepo(
      hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Ends Nov 15.", score = 0.9f)),
      onGenerate = { prompt ->
        generateCalls += 1
        if (prompt.contains("Return strict JSON")) {
          "   "
        } else {
          "Your lease ends Nov 15 [1]."
        }
      },
    )
    val blankAnswer = blankRepo.ask("When does my lease end?")
    assertThat(generateCalls).isEqualTo(2)
    assertThat(blankAnswer.answer).isEqualTo("Your lease ends Nov 15 [1].")

    val titlelessRepo = DefaultDocumentAskRepository(
      llmEngine = FakeLlmEngine(
        availability = LlmAvailability.Ready("Gemini Nano"),
        onGenerateStructuredAsk = {
          StructuredAskResult.Success(
            AskUiResponse(
              answer = "",
              cards = listOf(A2uiCard.Summary(title = "", summary = "Summary only", citations = listOf(1))),
            ),
          )
        },
        onGenerate = { "" },
      ),
      searchRepository = FakeSearchRepository(
        hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Ends Nov 15.", score = 0.9f)),
      ),
      fileStorage = FakeFileStorageRepository(),
      documentExtractor = FakeDocumentExtractor(),
      ioContext = Dispatchers.Unconfined,
    )
    val titlelessAnswer = titlelessRepo.ask("Summarize")
    assertThat(titlelessAnswer.answer).contains("Could not format the answer")
  }

  @Test
  fun compareVersions_handlesExtractionErrorsAndBlankTextWithoutCallingLlm(): Unit = runBlocking {
    val prevId = DocumentId("Downloads/lease_2024.txt")
    val latestId = DocumentId("Downloads/lease_2025.txt")
    val cases = listOf<Pair<() -> List<DocumentPage>, String>>(
      { throw IOException("Missing file") } to "read",
      { throw SecurityException("Locked PDF") } to "locked",
      { throw OcrUnavailableException("OCR missing", "Latin") } to "recognition",
      { emptyList<DocumentPage>() } to "readable text",
    )

    for ((extractorBehavior, expectedSnippet) in cases) {
      var llmCalls = 0
      val repo = DefaultDocumentAskRepository(
        llmEngine = FakeLlmEngine(
          availability = LlmAvailability.Ready("Gemini Nano"),
          onGenerate = {
            llmCalls += 1
            "Should not run"
          },
        ),
        searchRepository = FakeSearchRepository(emptyList()),
        fileStorage = FakeFileStorageRepository(),
        documentExtractor = FakeDocumentExtractor(onExtract = { extractorBehavior() }),
        ioContext = Dispatchers.Unconfined,
      )

      val result = repo.compareVersions(prevId, latestId)
      assertThat(llmCalls).isEqualTo(0)
      assertThat(result.errorReason).isNotNull()
      assertThat(result.errorReason!!.lowercase()).contains(expectedSnippet)
    }
  }

  @Test
  fun ask_salvagesTruncatedJsonAnswerWithoutLeakingRawJson(): Unit = runBlocking {
    val doc = metadata("Downloads/lease_2026.pdf", "lease_2026.pdf")
    var generateCalls = 0
    val repo = createRepo(
      hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Ends Nov 15.", score = 0.9f)),
      onGenerate = {
        generateCalls += 1
        """{"answer":"Your lease ends Nov 15 [1].","cards":[{"kind":"fact","title":"Lease"""
      },
    )

    val answer = repo.ask("When does my lease end?")
    assertThat(generateCalls).isEqualTo(1)
    assertThat(answer.answer).isEqualTo("Your lease ends Nov 15 [1].")
    assertThat(answer.answer).doesNotContain("{")
    assertThat(answer.answer).doesNotContain("\"cards\"")
    assertThat(answer.isGrounded).isTrue()
  }

  @Test
  fun ask_retriesPlainTextWhenFallbackReturnsUnrecoverableBrokenJson(): Unit = runBlocking {
    val doc = metadata("Downloads/lease_2026.pdf", "lease_2026.pdf")
    var generateCalls = 0
    val repo = createRepo(
      hits = listOf(SearchHit(doc.id, doc.displayName, pageNumber = 1, snippet = "Ends Nov 15.", score = 0.9f)),
      onGenerate = { prompt ->
        generateCalls += 1
        if (prompt.contains("Return strict JSON")) {
          """{"cards":[{"kind":"fact","title":"Broken"""
        } else {
          "Your lease ends on Nov 15 [1]."
        }
      },
    )

    val answer = repo.ask("When does my lease end?")
    assertThat(generateCalls).isEqualTo(2)
    assertThat(answer.answer).isEqualTo("Your lease ends on Nov 15 [1].")
    assertThat(answer.answer).doesNotContain("{")
    assertThat(answer.isGrounded).isTrue()
  }

  @Test
  fun ask_extractsCitationsAcrossAllA2uiCardVariants(): Unit = runBlocking {
    val doc1 = metadata("Downloads/a.pdf", "a.pdf")
    val doc2 = metadata("Downloads/b.pdf", "b.pdf")
    val doc3 = metadata("Downloads/c.pdf", "c.pdf")
    val repo = createRepo(
      hits = listOf(
        SearchHit(doc1.id, doc1.displayName, pageNumber = 1, snippet = "A", score = 0.9f),
        SearchHit(doc2.id, doc2.displayName, pageNumber = 1, snippet = "B", score = 0.8f),
        SearchHit(doc3.id, doc3.displayName, pageNumber = 1, snippet = "C", score = 0.7f),
      ),
      onGenerate = { "" },
    )

    val indices = repo.extractReferencedCitationIndices(
      answer = "No inline citations here.",
      cards = listOf(
        A2uiCard.Summary(title = "S", summary = "See [1]", citations = emptyList()),
        A2uiCard.FactCallout(title = "F", value = "$100 [2]", citations = emptyList()),
        A2uiCard.Timeline(
          title = "T",
          items = listOf(A2uiTimelineItem("May 1", "Due [3]")),
          citations = emptyList(),
        ),
        A2uiCard.ComparisonTable(
          title = "C",
          columnA = "Old",
          columnB = "New",
          rows = listOf(A2uiComparisonRow("Fee", "$10", "$20")),
          citations = listOf(1, 2),
        ),
      ),
    )
    assertThat(indices).containsExactly(1, 2, 3)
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
    private val onGenerateStructuredAsk: (String) -> StructuredAskResult = { StructuredAskResult.Unsupported },
    private val onGenerate: (String) -> String,
  ) : LlmEngine {
    override suspend fun checkAvailability(): LlmAvailability = availability
    override suspend fun prepareModel(): LlmAvailability = onPrepare()
    override suspend fun generate(prompt: String, maxOutputTokens: Int): String = onGenerate(prompt)
    override suspend fun generateStructuredAsk(prompt: String, maxOutputTokens: Int): StructuredAskResult =
      onGenerateStructuredAsk(prompt)
    override fun close() = Unit
  }

  private class FakeSearchRepository(private val hits: List<SearchHit>) : SearchRepository {
    var lastDossierId: String? = null
    var lastLimit: Int = -1

    override suspend fun instantSearch(
      query: String,
      limit: Int,
      dossierId: String?,
    ): List<DocumentMetadata> = emptyList()

    override suspend fun search(
      query: String,
      limit: Int,
      minScore: Float,
      dossierId: String?,
    ): List<SearchHit> {
      lastDossierId = dossierId
      lastLimit = limit
      return hits.take(limit)
    }
  }

  private class FakeFileStorageRepository(private val filesById: Map<DocumentId, File> = emptyMap()) :
    FileStorageRepository {
    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = filesById[id] ?: File("/tmp", id.relativePath)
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

  private class FakeDocumentExtractor(
    private val pagesByPath: Map<String, List<DocumentPage>> = emptyMap(),
    private val onExtract: (suspend (File) -> List<DocumentPage>)? = null,
  ) : DocumentExtractor {
    override suspend fun pageCount(file: File, type: DocumentType): Int = pagesByPath[file.name]?.size ?: 0
    override suspend fun extractPages(
      file: File,
      type: DocumentType,
      pageRange: IntRange?,
      ocrEnabled: Boolean,
    ): List<DocumentPage> = onExtract?.invoke(file) ?: pagesByPath[file.name].orEmpty()
    override suspend fun extractPageLayoutForRedaction(
      file: File,
      type: DocumentType,
      pageNumber: Int,
    ): DocumentPage? = pagesByPath[file.name]?.firstOrNull { it.pageNumber == pageNumber }
  }
}
