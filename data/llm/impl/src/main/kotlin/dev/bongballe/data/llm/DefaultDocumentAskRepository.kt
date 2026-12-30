package dev.bongballe.data.llm

import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DossierNamingRules
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.AskUiResponse
import dev.bongballe.libs.model.Citation
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.SearchHit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Grounded on-device RAG repository backed by [SearchRepository] and [LlmEngine].
 *
 * Enforces strict prompt character budgets, requests structured A2UI-lite JSON cards with graceful
 * plain-text fallback, supports multi-citation brackets (`[1, 2]`), and surfaces distinct error
 * reasons without swallowing [CancellationException].
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DefaultDocumentAskRepository(
  private val llmEngine: LlmEngine,
  private val searchRepository: SearchRepository,
  private val dossierRepository: DossierRepository,
  private val fileStorage: FileStorageRepository,
  private val documentExtractor: DocumentExtractor,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : DocumentAskRepository {

  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
  }

  override suspend fun checkAvailability(): LlmAvailability =
    withContext(ioContext) { llmEngine.checkAvailability() }

  override suspend fun prepareModel(): LlmAvailability =
    withContext(ioContext) { llmEngine.prepareModel() }

  override suspend fun ask(
    question: String,
    dossierId: String?,
    maxContextChunks: Int,
  ): AskAnswer =
    withContext(ioContext) {
      val trimmed = question.trim()
      if (trimmed.isEmpty()) {
        return@withContext AskAnswer(
          answer = "Please enter a question about your documents.",
          citations = emptyList(),
          isGrounded = false,
        )
      }

      val startMark = TimeSource.Monotonic.markNow()
      logcat(LogPriority.INFO) {
        "Ask started: scopedToDossier=${dossierId != null}, maxContextChunks=$maxContextChunks"
      }

      val availability = llmEngine.checkAvailability()
      if (availability !is LlmAvailability.Ready) {
        val reason = availability.toReasonString()
        logcat(LogPriority.WARN) { "Ask skipped because LLM unavailable: $reason" }
        return@withContext AskAnswer(
          answer = reason,
          citations = emptyList(),
          isGrounded = false,
          errorReason = reason,
        )
      }

      val hits = retrieveContextHits(trimmed, dossierId, maxContextChunks)
      if (hits.isEmpty()) {
        logcat(LogPriority.INFO) { "Ask found 0 matching local documents" }
        return@withContext AskAnswer(
          answer = "No matching local documents were found for this question.",
          citations = emptyList(),
          isGrounded = false,
        )
      }

      val allCitations =
        hits.mapIndexed { idx, hit ->
          Citation(
            index = idx + 1,
            documentId = hit.documentId,
            displayName = hit.displayName,
            pageNumber = hit.pageNumber,
            excerpt = hit.snippet.take(MAX_CITATION_EXCERPT_CHARS),
          )
        }
      val prompt = buildAskPrompt(trimmed, allCitations)

      try {
        val rawOutput = llmEngine.generate(prompt)
        val parsed = parseAskUiResponse(rawOutput)
        val referencedIndices = extractReferencedCitationIndices(parsed.answer, parsed.cards)
        val matchedCitations = allCitations.filter { it.index in referencedIndices }
        val usedCitations = matchedCitations.ifEmpty { allCitations }
        val isGrounded = matchedCitations.isNotEmpty()
        logcat(LogPriority.INFO) {
          "Ask completed: citations=${usedCitations.size}, cards=${parsed.cards.size}, " +
            "grounded=$isGrounded, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        AskAnswer(
          answer = parsed.answer.ifBlank { rawOutput.trim() },
          citations = usedCitations,
          cards = parsed.cards,
          isGrounded = isGrounded,
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: LlmQuotaExceededException) {
        logcat(LogPriority.WARN) { "Ask hit LLM quota: ${e.message}" }
        failedAskAnswer(allCitations, e.message ?: "On-device AI quota exceeded.")
      } catch (e: LlmBackgroundBlockedException) {
        logcat(LogPriority.WARN) { "Ask blocked in background: ${e.message}" }
        failedAskAnswer(allCitations, e.message ?: "Keep the app open to ask questions.")
      } catch (e: LlmTransientException) {
        logcat(LogPriority.WARN) { "Ask hit transient LLM error: ${e.asLog()}" }
        failedAskAnswer(allCitations, e.message ?: "On-device AI is temporarily unavailable.")
      } catch (e: IllegalStateException) {
        logcat(LogPriority.ERROR) { "Ask generation failed: ${e.asLog()}" }
        failedAskAnswer(allCitations, e.message?.takeIf { it.isNotBlank() } ?: "On-device inference failed.")
      }
    }

  override suspend fun compareVersions(
    previousId: DocumentId,
    latestId: DocumentId,
  ): DocumentComparison =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      logcat(LogPriority.INFO) { "Version comparison started" }
      val availability = llmEngine.checkAvailability()
      if (availability !is LlmAvailability.Ready) {
        val reason = availability.toReasonString()
        logcat(LogPriority.WARN) { "Version comparison skipped because LLM unavailable: $reason" }
        return@withContext DocumentComparison(
          previousDocumentId = previousId,
          latestDocumentId = latestId,
          summary = reason,
          keyChanges = emptyList(),
          citations = emptyList(),
          errorReason = reason,
        )
      }

      val prevText = extractBoundedDocumentText(previousId)
      val latestText = extractBoundedDocumentText(latestId)
      val citations =
        listOf(
          Citation(
            index = 1,
            documentId = previousId,
            displayName = previousId.relativePath.substringAfterLast('/'),
            pageNumber = 1,
            excerpt = prevText.take(MAX_CITATION_EXCERPT_CHARS),
          ),
          Citation(
            index = 2,
            documentId = latestId,
            displayName = latestId.relativePath.substringAfterLast('/'),
            pageNumber = 1,
            excerpt = latestText.take(MAX_CITATION_EXCERPT_CHARS),
          ),
        )

      val prompt = buildComparePrompt(citations[0].displayName, prevText, citations[1].displayName, latestText)
      try {
        val raw = llmEngine.generate(prompt)
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val bulletLines =
          lines
            .filter { it.startsWith("-") || it.startsWith("*") || it.startsWith("•") }
            .map { it.trimStart('-', '*', '•', ' ') }
            .filter { it.isNotEmpty() }
        val summary = lines.firstOrNull { !it.startsWith("-") && !it.startsWith("*") && !it.startsWith("•") }
          ?: raw.trim()
        logcat(LogPriority.INFO) {
          "Version comparison completed: keyChanges=${bulletLines.size}, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        DocumentComparison(
          previousDocumentId = previousId,
          latestDocumentId = latestId,
          summary = summary,
          keyChanges = bulletLines,
          citations = citations,
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: LlmQuotaExceededException) {
        logcat(LogPriority.WARN) { "Version comparison hit LLM quota: ${e.message}" }
        failedComparison(previousId, latestId, citations, e.message ?: "On-device AI quota exceeded.")
      } catch (e: LlmBackgroundBlockedException) {
        logcat(LogPriority.WARN) { "Version comparison blocked in background: ${e.message}" }
        failedComparison(previousId, latestId, citations, e.message ?: "Keep the app open to compare documents.")
      } catch (e: LlmTransientException) {
        logcat(LogPriority.WARN) { "Version comparison hit transient LLM error: ${e.asLog()}" }
        failedComparison(previousId, latestId, citations, e.message ?: "On-device AI is temporarily unavailable.")
      } catch (e: IllegalStateException) {
        logcat(LogPriority.ERROR) { "Version comparison failed: ${e.asLog()}" }
        failedComparison(
          previousId,
          latestId,
          citations,
          e.message?.takeIf { it.isNotBlank() } ?: "Document comparison failed.",
        )
      }
    }

  override suspend fun suggestDossierLabel(
    documentTitles: List<String>,
    excerpts: List<String>,
  ): String? =
    withContext(ioContext) {
      if (documentTitles.isEmpty()) return@withContext null
      val meaningfulTitles = documentTitles.filter { !DossierNamingRules.isOpaqueFilename(it) }
      if (meaningfulTitles.isEmpty() && excerpts.isEmpty()) return@withContext null
      if (llmEngine.checkAvailability() !is LlmAvailability.Ready) return@withContext null

      val prompt = buildString {
        appendLine("Suggest a specific 1 to 3 word topic, entity, or event name for these related documents.")
        appendLine("Good examples: Apartment Lease, 2026 Taxes, DevFest, Honda Civic.")
        appendLine(
          "Never use generic names like Photos, Photos and Notes, Documents, Personal Documents, " +
            "Project Files, Images, Files, Notes, Media, or Misc.",
        )
        appendLine("If the documents do not share one specific topic, respond with NONE.")
        appendLine("Respond with ONLY the name (or NONE), no quotes or punctuation.")
        if (meaningfulTitles.isNotEmpty()) {
          appendLine("## Titles")
          meaningfulTitles.take(MAX_LABEL_DOCS).forEach { title -> appendLine("- ${title.take(120)}") }
        }
        if (excerpts.isNotEmpty()) {
          appendLine("## Excerpts")
          excerpts.take(MAX_LABEL_EXCERPTS).forEach { excerpt -> appendLine("- ${excerpt.take(200)}") }
        }
      }.take(MAX_PROMPT_CHARS)

      try {
        val candidate =
          llmEngine.generate(prompt, maxOutputTokens = 24)
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?.trim('"', '\'', '.', ':')
            ?.take(MAX_LABEL_CHARS)
        candidate?.takeIf { it.isNotBlank() && !DossierNamingRules.isGenericDossierLabel(it) }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: IllegalStateException) {
        logcat(LogPriority.WARN) { "Dossier label suggestion failed: ${e.asLog()}" }
        null
      }
    }

  private fun failedAskAnswer(citations: List<Citation>, reason: String): AskAnswer = AskAnswer(
    answer = "Could not generate an answer: $reason",
    citations = citations,
    isGrounded = false,
    errorReason = reason,
  )

  private fun failedComparison(
    previousId: DocumentId,
    latestId: DocumentId,
    citations: List<Citation>,
    reason: String,
  ): DocumentComparison = DocumentComparison(
    previousDocumentId = previousId,
    latestDocumentId = latestId,
    summary = "Could not compare documents: $reason",
    keyChanges = emptyList(),
    citations = citations,
    errorReason = reason,
  )

  private suspend fun retrieveContextHits(
    question: String,
    dossierId: String?,
    maxContextChunks: Int,
  ): List<SearchHit> {
    val allowedIds =
      if (dossierId != null) {
        dossierRepository.observeDossiers().first().firstOrNull { it.id == dossierId }?.documentIds?.toSet()
      } else {
        null
      }
    val rawHits = searchRepository.search(question, limit = maxContextChunks * 3)
    val filtered =
      if (allowedIds != null) {
        rawHits.filter { it.documentId in allowedIds }
      } else {
        rawHits
      }
    return filtered.take(maxContextChunks.coerceAtLeast(1))
  }

  private suspend fun extractBoundedDocumentText(id: DocumentId): String {
    val file = fileStorage.resolveFile(id)
    val type = dev.bongballe.data.files.DocumentTypeResolver.resolve(file.name)
    if (type == DocumentType.OTHER) return ""
    val pages = documentExtractor.extractPages(file, type, pageRange = 1..MAX_COMPARE_PAGES)
    return pages.joinToString("\n") { it.text }.trim().take(MAX_COMPARE_DOC_CHARS)
  }

  internal fun buildAskPrompt(question: String, citations: List<Citation>): String {
    val header = buildString {
      appendLine("You are an offline personal document assistant. Answer ONLY from the sources below.")
      appendLine("Cite sources inline using brackets like [1] or [1, 2].")
      appendLine(
        "Return strict JSON matching: " +
          """{"answer":"...","cards":[{"title":"...","summary":"...","highlights":["..."],"citations":[1]}]}""",
      )
      appendLine()
      appendLine("## Question")
      appendLine(question.take(MAX_QUESTION_CHARS))
      appendLine()
      appendLine("## Sources")
    }

    val builder = StringBuilder(header)
    for (citation in citations) {
      val pageSuffix = citation.pageNumber?.let { " (p.$it)" }.orEmpty()
      val entry = "[${citation.index}] ${citation.displayName}$pageSuffix: ${citation.excerpt.take(MAX_CHUNK_CHARS)}\n"
      if (builder.length + entry.length > MAX_PROMPT_CHARS) {
        val remaining = (MAX_PROMPT_CHARS - builder.length).coerceAtLeast(0)
        if (remaining > MIN_APPEND_CHARS) {
          builder.append(entry.take(remaining))
        }
        break
      }
      builder.append(entry)
    }
    return builder.toString()
  }

  private fun buildComparePrompt(
    prevName: String,
    prevText: String,
    latestName: String,
    latestText: String,
  ): String =
    buildString {
      appendLine("Compare these two document versions and list concrete changes in terms, dates, or amounts.")
      appendLine("Start with a 1-sentence summary, then bullet points starting with '- ' citing [1] and [2].")
      appendLine()
      appendLine("## [1] Previous ($prevName)")
      appendLine(prevText.take(MAX_COMPARE_DOC_CHARS))
      appendLine()
      appendLine("## [2] Latest ($latestName)")
      appendLine(latestText.take(MAX_COMPARE_DOC_CHARS))
    }.take(MAX_PROMPT_CHARS)

  internal fun parseAskUiResponse(rawOutput: String): AskUiResponse {
    val trimmed = rawOutput.trim()
    val unfenced =
      trimmed
        .removePrefix("```json")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
    val jsonStart = unfenced.indexOf('{')
    val jsonEnd = unfenced.lastIndexOf('}')
    if (jsonStart >= 0 && jsonEnd > jsonStart) {
      val candidate = unfenced.substring(jsonStart, jsonEnd + 1)
      val decoded = runCatching { json.decodeFromString<AskUiResponse>(candidate) }
        .onFailure { e ->
          logcat(LogPriority.WARN) { "Ask JSON decode failed; falling back to plain text: ${e.asLog()}" }
        }
        .getOrNull()
      if (decoded != null && decoded.answer.isNotBlank()) {
        return decoded
      }
    }
    return AskUiResponse(answer = trimmed, cards = emptyList())
  }

  internal fun extractReferencedCitationIndices(
    answer: String,
    cards: List<A2uiCard>,
  ): Set<Int> {
    val indices = LinkedHashSet<Int>()
    for (match in CITATION_BRACKET_REGEX.findAll(answer)) {
      val inside = match.groupValues[1]
      inside.split(',').forEach { token ->
        token.trim().toIntOrNull()?.let { indices.add(it) }
      }
    }
    cards.forEach { card ->
      indices.addAll(card.citations)
      for (match in CITATION_BRACKET_REGEX.findAll(card.summary)) {
        match.groupValues[1].split(',').forEach { token ->
          token.trim().toIntOrNull()?.let { indices.add(it) }
        }
      }
    }
    return indices
  }

  private fun LlmAvailability.toReasonString(): String =
    when (this) {
      is LlmAvailability.Ready -> "Ready"
      LlmAvailability.Downloadable -> "Gemini Nano is ready to set up in Settings."
      LlmAvailability.Downloading -> "Gemini Nano is preparing on your device."
      is LlmAvailability.Unavailable -> reason
      is LlmAvailability.Error -> reason
    }

  companion object {
    const val MAX_PROMPT_CHARS = 8_000
    private const val MAX_QUESTION_CHARS = 500
    private const val MAX_CHUNK_CHARS = 900
    private const val MAX_CITATION_EXCERPT_CHARS = 600
    private const val MAX_COMPARE_DOC_CHARS = 3_200
    private const val MAX_COMPARE_PAGES = 10
    private const val MAX_LABEL_DOCS = 6
    private const val MAX_LABEL_EXCERPTS = 4
    private const val MAX_LABEL_CHARS = 48
    private const val MIN_APPEND_CHARS = 40

    // Matches single ([1]) and multi-citation brackets ([1, 2], [1, 3, 4]).
    private val CITATION_BRACKET_REGEX = Regex("\\[(\\d+(?:\\s*,\\s*\\d+)*)]")
  }
}
