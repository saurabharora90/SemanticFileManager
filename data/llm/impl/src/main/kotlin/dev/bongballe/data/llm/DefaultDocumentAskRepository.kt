package dev.bongballe.data.llm

import dev.bongballe.data.files.DocumentTypeResolver
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DossierNamingRules
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.OcrUnavailableException
import dev.bongballe.libs.model.A2uiAction
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.A2uiComparisonRow
import dev.bongballe.libs.model.A2uiTimelineItem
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
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Grounded on-device RAG repository backed by [SearchRepository] and [LlmEngine].
 *
 * Enforces strict prompt character budgets, prefers ML Kit GenAI structured output with hardened
 * JSON repair and plain-text retry fallback so raw JSON never leaks to the UI, supports
 * multi-citation brackets (`[1, 2]`), synthesizes grounded [A2uiAction] chips from retrieved
 * citations, and surfaces distinct error reasons without swallowing [CancellationException].
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DefaultDocumentAskRepository(
  private val llmEngine: LlmEngine,
  private val searchRepository: SearchRepository,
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
      logcat(LogPriority.INFO, tag = LOG_TAG) {
        "Ask started: scopedToDossier=${dossierId != null}, maxContextChunks=$maxContextChunks"
      }

      val availability = llmEngine.checkAvailability()
      if (availability !is LlmAvailability.Ready) {
        val reason = availability.toReasonString()
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Ask skipped because LLM unavailable: $reason" }
        return@withContext AskAnswer(
          answer = reason,
          citations = emptyList(),
          isGrounded = false,
          errorReason = reason,
        )
      }

      val hits = retrieveContextHits(trimmed, dossierId, maxContextChunks)
      if (hits.isEmpty()) {
        logcat(LogPriority.INFO, tag = LOG_TAG) { "Ask found 0 matching local documents" }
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

      try {
        val structured = llmEngine.generateStructuredAsk(
          prompt = buildStructuredAskPrompt(trimmed, allCitations),
          maxOutputTokens = ASK_MAX_OUTPUT_TOKENS,
        )
        val parsed = when (structured) {
          is StructuredAskResult.Success -> structured.response
          StructuredAskResult.Unsupported -> {
            val rawOutput = llmEngine.generate(
              prompt = buildAskPrompt(trimmed, allCitations),
              maxOutputTokens = ASK_MAX_OUTPUT_TOKENS,
            )
            parseAskUiResponseOrNull(rawOutput) ?: run {
              logcat(LogPriority.WARN, tag = LOG_TAG) {
                "Ask JSON fallback returned unrecoverable JSON; retrying plain text"
              }
              val plainOutput = llmEngine.generate(
                prompt = buildPlainTextAskPrompt(trimmed, allCitations),
                maxOutputTokens = DEFAULT_PLAIN_TEXT_MAX_TOKENS,
              )
              AskUiResponse(answer = sanitizePlainTextAnswer(plainOutput), cards = emptyList())
            }
          }
          StructuredAskResult.Failed -> {
            logcat(LogPriority.WARN, tag = LOG_TAG) { "Structured Ask failed; retrying once with plain text prompt" }
            val plainOutput = llmEngine.generate(
              prompt = buildPlainTextAskPrompt(trimmed, allCitations),
              maxOutputTokens = DEFAULT_PLAIN_TEXT_MAX_TOKENS,
            )
            AskUiResponse(answer = sanitizePlainTextAnswer(plainOutput), cards = emptyList())
          }
        }
        val groundedCards = enrichCardsWithGroundedActions(parsed.cards, allCitations)
        val referencedIndices = extractReferencedCitationIndices(parsed.answer, groundedCards)
        val matchedCitations = allCitations.filter { it.index in referencedIndices }
        val usedCitations = matchedCitations.ifEmpty { allCitations }
        val isGrounded = matchedCitations.isNotEmpty()
        val finalAnswer = parsed.answer.ifBlank {
          groundedCards.firstNotNullOfOrNull { it.title.takeIf(String::isNotBlank) }
            ?: UNREADABLE_ANSWER_FALLBACK
        }
        logcat(LogPriority.INFO, tag = LOG_TAG) {
          "Ask completed: structured=${structured.logName}, citations=${usedCitations.size}, " +
            "cards=${groundedCards.size}, grounded=$isGrounded, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        AskAnswer(
          answer = finalAnswer,
          citations = usedCitations,
          cards = groundedCards,
          isGrounded = isGrounded,
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: LlmQuotaExceededException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Ask hit LLM quota: ${e.message}" }
        failedAskAnswer(allCitations, e.message ?: "On-device AI quota exceeded.")
      } catch (e: LlmBackgroundBlockedException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Ask blocked in background: ${e.message}" }
        failedAskAnswer(allCitations, e.message ?: "Keep the app open to ask questions.")
      } catch (e: LlmTransientException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Ask hit transient LLM error: ${e.asLog()}" }
        failedAskAnswer(allCitations, e.message ?: "On-device AI is temporarily unavailable.")
      } catch (e: IllegalStateException) {
        logcat(LogPriority.ERROR, tag = LOG_TAG) { "Ask generation failed: ${e.asLog()}" }
        failedAskAnswer(allCitations, e.message?.takeIf { it.isNotBlank() } ?: "On-device inference failed.")
      }
    }

  override suspend fun compareVersions(
    previousId: DocumentId,
    latestId: DocumentId,
  ): DocumentComparison =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      logcat(LogPriority.INFO, tag = LOG_TAG) { "Version comparison started" }
      val availability = llmEngine.checkAvailability()
      if (availability !is LlmAvailability.Ready) {
        val reason = availability.toReasonString()
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Version comparison skipped because LLM unavailable: $reason" }
        return@withContext DocumentComparison(
          previousDocumentId = previousId,
          latestDocumentId = latestId,
          summary = reason,
          keyChanges = emptyList(),
          citations = emptyList(),
          errorReason = reason,
        )
      }

      val (prevText, latestText) = try {
        extractBoundedDocumentText(previousId) to extractBoundedDocumentText(latestId)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: IOException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Version comparison could not read files (${e::class.simpleName})" }
        return@withContext failedComparison(
          previousId,
          latestId,
          emptyList(),
          "Could not read one or both documents from storage.",
        )
      } catch (e: SecurityException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) {
          "Version comparison denied storage/PDF access (${e::class.simpleName})"
        }
        return@withContext failedComparison(
          previousId,
          latestId,
          emptyList(),
          "One of the documents is locked or inaccessible.",
        )
      } catch (e: OcrUnavailableException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Version comparison OCR unavailable (script=${e.scriptName})" }
        return@withContext failedComparison(
          previousId,
          latestId,
          emptyList(),
          "Text recognition is currently unavailable for one of these documents.",
        )
      }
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
      if (prevText.isBlank() || latestText.isBlank()) {
        logcat(LogPriority.INFO, tag = LOG_TAG) { "Version comparison skipped because extracted text was blank" }
        return@withContext failedComparison(
          previousId,
          latestId,
          citations,
          "Could not extract readable text from both documents to compare.",
        )
      }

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
        logcat(LogPriority.INFO, tag = LOG_TAG) {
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
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Version comparison hit LLM quota: ${e.message}" }
        failedComparison(previousId, latestId, citations, e.message ?: "On-device AI quota exceeded.")
      } catch (e: LlmBackgroundBlockedException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Version comparison blocked in background: ${e.message}" }
        failedComparison(previousId, latestId, citations, e.message ?: "Keep the app open to compare documents.")
      } catch (e: LlmTransientException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Version comparison hit transient LLM error: ${e.asLog()}" }
        failedComparison(previousId, latestId, citations, e.message ?: "On-device AI is temporarily unavailable.")
      } catch (e: IllegalStateException) {
        logcat(LogPriority.ERROR, tag = LOG_TAG) { "Version comparison failed: ${e.asLog()}" }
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
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Dossier label suggestion failed: ${e.asLog()}" }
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
  ): List<SearchHit> = searchRepository.search(
    query = question,
    limit = maxContextChunks.coerceAtLeast(1),
    dossierId = dossierId,
  )

  private suspend fun extractBoundedDocumentText(id: DocumentId): String {
    val file = fileStorage.resolveFile(id)
    val type = dev.bongballe.data.files.DocumentTypeResolver.resolve(file.name)
    if (type == DocumentType.OTHER) return ""
    val pages = documentExtractor.extractPages(file, type, pageRange = 1..MAX_COMPARE_PAGES)
    return pages.joinToString("\n") { it.text }.trim().take(MAX_COMPARE_DOC_CHARS)
  }

  internal fun buildStructuredAskPrompt(question: String, citations: List<Citation>): String =
    buildSourcesPrompt(
      instructions = buildString {
        appendLine("You are an offline personal document assistant. Answer ONLY from the sources below.")
        appendLine("Cite sources inline using brackets like [1] or [1, 2].")
        appendLine("Include up to 2 structured cards when helpful:")
        appendLine("- kind='fact': single key value/amount/date (primaryText=value, secondaryText=short note).")
        appendLine("- kind='timeline': deadlines/events (items: label=readable date, value=event, extra=YYYY-MM-DD).")
        appendLine(
          "- kind='comparison': comparing 2 sources (secondaryText=col A, tertiaryText=col B, " +
            "items: label=field, value=A, extra=B).",
        )
        appendLine("- kind='summary': brief summary (primaryText) and bullet highlights (items: label=bullet).")
      },
      question = question,
      citations = citations,
    )

  internal fun buildAskPrompt(question: String, citations: List<Citation>): String =
    buildSourcesPrompt(
      instructions = buildString {
        appendLine("You are an offline personal document assistant. Answer ONLY from the sources below.")
        appendLine("Cite sources inline using brackets like [1] or [1, 2].")
        appendLine(
          "Return strict JSON matching: " +
            """{"answer":"...","cards":[{"kind":"summary|fact|timeline|comparison","title":"...",""" +
            """"primaryText":"...","secondaryText":"...","tertiaryText":"...",""" +
            """"items":[{"label":"...","value":"...","extra":"..."}],"citations":[1]}]}""",
        )
        appendLine("- kind='fact': primaryText=value, secondaryText=short note.")
        appendLine("- kind='timeline': items label=readable date, value=event, extra=YYYY-MM-DD.")
        appendLine(
          "- kind='comparison': secondaryText=col A, tertiaryText=col B, items label=field, value=A, extra=B.",
        )
        appendLine("- kind='summary': primaryText=brief summary, items label=bullet.")
      },
      question = question,
      citations = citations,
    )

  internal fun buildPlainTextAskPrompt(question: String, citations: List<Citation>): String =
    buildSourcesPrompt(
      instructions = buildString {
        appendLine("You are an offline personal document assistant. Answer ONLY from the sources below.")
        appendLine("Reply in 1 to 3 plain sentences citing sources like [1]. Do NOT output JSON or markdown.")
      },
      question = question,
      citations = citations,
    )

  private fun buildSourcesPrompt(
    instructions: String,
    question: String,
    citations: List<Citation>,
  ): String {
    val header = buildString {
      append(instructions)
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

  internal fun parseAskUiResponse(rawOutput: String): AskUiResponse =
    parseAskUiResponseOrNull(rawOutput)
      ?: AskUiResponse(answer = UNREADABLE_ANSWER_FALLBACK, cards = emptyList())

  internal fun parseAskUiResponseOrNull(rawOutput: String): AskUiResponse? {
    val unfenced = stripMarkdownFence(rawOutput)
    if (unfenced.isEmpty()) {
      return null
    }
    val jsonStart = unfenced.indexOf('{')
    val jsonEnd = unfenced.lastIndexOf('}')
    if (jsonStart >= 0 && jsonEnd > jsonStart) {
      val candidate = unfenced.substring(jsonStart, jsonEnd + 1)
      val decoded = try {
        json.decodeFromString<FallbackAskResponseDto>(candidate)
      } catch (_: SerializationException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) {
          "Ask JSON decode failed (SerializationException, chars=${candidate.length}); attempting answer salvage"
        }
        null
      }
      if (decoded != null) {
        val mapped = decoded.toAskUiResponseOrNull()
        if (mapped != null) {
          return mapped
        }
      }
    }
    val salvaged = extractJsonStringField(unfenced, "answer")?.trim()
    if (!salvaged.isNullOrBlank() && !looksLikeRawJson(salvaged)) {
      return AskUiResponse(answer = salvaged, cards = emptyList())
    }
    if (looksLikeRawJson(unfenced)) {
      return null
    }
    return AskUiResponse(answer = unfenced, cards = emptyList())
  }

  private fun sanitizePlainTextAnswer(rawOutput: String): String {
    val unfenced = stripMarkdownFence(rawOutput)
    val salvaged = extractJsonStringField(unfenced, "answer")?.trim()
    return when {
      !salvaged.isNullOrBlank() && !looksLikeRawJson(salvaged) -> salvaged
      unfenced.isBlank() || looksLikeRawJson(unfenced) -> UNREADABLE_ANSWER_FALLBACK
      else -> unfenced
    }
  }

  private fun stripMarkdownFence(rawOutput: String): String {
    val trimmed = rawOutput.trim()
    if (!trimmed.startsWith("```")) return trimmed
    val newlineIndex = trimmed.indexOf('\n')
    val afterOpen = if (newlineIndex >= 0) {
      trimmed.substring(newlineIndex + 1)
    } else {
      trimmed.removePrefix("```").trimStart()
    }
    return afterOpen.removeSuffix("```").trim()
  }

  internal fun looksLikeRawJson(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) return true
    return RAW_JSON_KEY_REGEX.containsMatchIn(trimmed)
  }

  internal fun extractJsonStringField(raw: String, fieldName: String): String? {
    val keyPattern = Regex("\"${Regex.escape(fieldName)}\"\\s*:\\s*\"")
    val match = keyPattern.find(raw) ?: return null
    val result = StringBuilder()
    var i = match.range.last + 1
    while (i < raw.length) {
      val ch = raw[i]
      if (ch == '"') {
        return result.toString()
      }
      if (ch == '\\') {
        if (i + 1 >= raw.length) {
          return result.toString().takeIf { it.isNotBlank() }
        }
        val next = raw[i + 1]
        when (next) {
          '"', '\\', '/' -> {
            result.append(next)
            i += 2
          }
          'n' -> {
            result.append('\n')
            i += 2
          }
          'r' -> {
            result.append('\r')
            i += 2
          }
          't' -> {
            result.append('\t')
            i += 2
          }
          'b' -> {
            result.append('\b')
            i += 2
          }
          'f' -> {
            result.append('\u000C')
            i += 2
          }
          'u' -> {
            if (i + 5 < raw.length) {
              val codePoint = raw.substring(i + 2, i + 6).toIntOrNull(16)
              if (codePoint != null) {
                result.append(codePoint.toChar())
              }
              i += 6
            } else {
              return result.toString().takeIf { it.isNotBlank() }
            }
          }
          else -> {
            result.append(next)
            i += 2
          }
        }
      } else {
        result.append(ch)
        i += 1
      }
    }
    return result.toString().takeIf { it.isNotBlank() }
  }

  private fun enrichCardsWithGroundedActions(
    cards: List<A2uiCard>,
    allCitations: List<Citation>,
  ): List<A2uiCard> {
    if (allCitations.isEmpty()) return cards
    val citationByIndex = allCitations.associateBy { it.index }
    val validRange = 1..allCitations.size
    val allDistinctDocs = allCitations.distinctBy { it.documentId }
    return cards.map { card ->
      val explicitIndices = card.citations.filter { it in validRange }.distinct()
      val resolvedIndices = when {
        explicitIndices.isNotEmpty() -> explicitIndices
        else -> {
          val inline = extractCardInlineCitationIndices(card).filter { it in validRange }.distinct()
          when {
            inline.isNotEmpty() -> inline
            allCitations.size == 1 -> listOf(1)
            else -> emptyList()
          }
        }
      }
      val cardCitations = resolvedIndices.mapNotNull { citationByIndex[it] }
      val primaryCitation = cardCitations.firstOrNull()
      val actions = buildList {
        if (card is A2uiCard.Timeline && primaryCitation != null) {
          val datedItem = card.items.firstOrNull { !it.isoDate.isNullOrBlank() }
          val dueDateIso = datedItem?.isoDate
          if (datedItem != null && dueDateIso != null) {
            add(
              A2uiAction.AddDeadlineReminder(
                title = datedItem.title,
                dueDateIso = dueDateIso,
                documentId = primaryCitation.documentId,
                label = "Add to calendar",
              ),
            )
          }
        }
        if (card is A2uiCard.ComparisonTable) {
          val citedDocs = cardCitations.distinctBy { it.documentId }
          val candidateDocs = when {
            citedDocs.size >= 2 -> citedDocs.take(2)
            allDistinctDocs.size == 2 -> allDistinctDocs
            else -> emptyList()
          }
          if (candidateDocs.size == 2) {
            val (previousDoc, latestDoc) = orderDocumentsChronologically(candidateDocs[0], candidateDocs[1])
            add(
              A2uiAction.CompareDocuments(
                previousDocumentId = previousDoc.documentId,
                latestDocumentId = latestDoc.documentId,
                label = "Compare versions",
              ),
            )
          }
        } else if (primaryCitation != null) {
          val docType = DocumentTypeResolver.resolve(primaryCitation.displayName)
          if (docType == DocumentType.PDF || docType == DocumentType.IMAGE) {
            add(
              A2uiAction.RedactAndShare(
                documentId = primaryCitation.documentId,
                label = "Share clean",
              ),
            )
          }
        }
        if (isEmpty() && primaryCitation != null) {
          add(
            A2uiAction.OpenDocument(
              documentId = primaryCitation.documentId,
              pageNumber = primaryCitation.pageNumber,
              label = primaryCitation.pageNumber?.let { "Open p.$it" } ?: "Open source",
            ),
          )
        }
      }.distinct().take(MAX_ACTIONS_PER_CARD)

      when (card) {
        is A2uiCard.Summary -> card.copy(citations = resolvedIndices, actions = actions)
        is A2uiCard.FactCallout -> card.copy(citations = resolvedIndices, actions = actions)
        is A2uiCard.Timeline -> card.copy(citations = resolvedIndices, actions = actions)
        is A2uiCard.ComparisonTable -> card.copy(citations = resolvedIndices, actions = actions)
      }
    }
  }

  private fun orderDocumentsChronologically(first: Citation, second: Citation): Pair<Citation, Citation> {
    val firstMod = fileStorage.resolveFile(first.documentId).lastModified()
    val secondMod = fileStorage.resolveFile(second.documentId).lastModified()
    return if (firstMod > 0L && secondMod > 0L && firstMod != secondMod) {
      if (firstMod < secondMod) first to second else second to first
    } else {
      first to second
    }
  }

  internal fun extractReferencedCitationIndices(
    answer: String,
    cards: List<A2uiCard>,
  ): Set<Int> {
    val indices = LinkedHashSet<Int>()
    collectCitationIndicesFromText(answer, indices)
    cards.forEach { card ->
      indices.addAll(card.citations)
      indices.addAll(extractCardInlineCitationIndices(card))
    }
    return indices
  }

  private fun extractCardInlineCitationIndices(card: A2uiCard): Set<Int> {
    val indices = LinkedHashSet<Int>()
    collectCitationIndicesFromText(card.title, indices)
    when (card) {
      is A2uiCard.Summary -> {
        collectCitationIndicesFromText(card.summary, indices)
        card.highlights.forEach { collectCitationIndicesFromText(it, indices) }
      }
      is A2uiCard.FactCallout -> {
        collectCitationIndicesFromText(card.value, indices)
        collectCitationIndicesFromText(card.subtitle, indices)
      }
      is A2uiCard.Timeline -> {
        card.items.forEach { item ->
          collectCitationIndicesFromText(item.dateLabel, indices)
          collectCitationIndicesFromText(item.title, indices)
          collectCitationIndicesFromText(item.detail, indices)
        }
      }
      is A2uiCard.ComparisonTable -> {
        collectCitationIndicesFromText(card.columnA, indices)
        collectCitationIndicesFromText(card.columnB, indices)
        card.rows.forEach { row ->
          collectCitationIndicesFromText(row.label, indices)
          collectCitationIndicesFromText(row.valueA, indices)
          collectCitationIndicesFromText(row.valueB, indices)
        }
      }
    }
    return indices
  }

  private fun collectCitationIndicesFromText(text: String, out: MutableSet<Int>) {
    for (match in CITATION_BRACKET_REGEX.findAll(text)) {
      match.groupValues[1].split(',').forEach { token ->
        token.trim().toIntOrNull()?.let { out.add(it) }
      }
    }
  }

  private fun LlmAvailability.toReasonString(): String =
    when (this) {
      is LlmAvailability.Ready -> "Ready"
      LlmAvailability.Downloadable -> "Gemini Nano is ready to set up in Settings."
      LlmAvailability.Downloading -> "Gemini Nano is preparing on your device."
      is LlmAvailability.Unavailable -> reason
      is LlmAvailability.Error -> reason
    }

  @Serializable
  private data class FallbackAskResponseDto(
    val answer: String = "",
    val cards: List<FallbackAskCardDto> = emptyList(),
  ) {
    fun toAskUiResponseOrNull(): AskUiResponse? {
      val trimmedAnswer = answer.trim()
      val mappedCards = cards.mapNotNull { it.toA2uiCardOrNull() }
      if (trimmedAnswer.isBlank() && mappedCards.isEmpty()) return null
      return AskUiResponse(answer = trimmedAnswer, cards = mappedCards)
    }
  }

  @Serializable
  private data class FallbackAskCardDto(
    val kind: String = "summary",
    val title: String = "",
    val summary: String = "",
    val highlights: List<String> = emptyList(),
    val value: String = "",
    val subtitle: String = "",
    val primaryText: String = "",
    val secondaryText: String = "",
    val tertiaryText: String = "",
    val columnA: String = "",
    val columnB: String = "",
    val items: List<FallbackAskItemDto> = emptyList(),
    val rows: List<FallbackAskRowDto> = emptyList(),
    val citations: List<Int> = emptyList(),
  ) {
    fun toA2uiCardOrNull(): A2uiCard? {
      val cleanTitle = title.trim()
      val positiveCitations = citations.filter { it >= 1 }.distinct()
      return when (kind.trim().lowercase(Locale.ROOT)) {
        "fact", "fact_callout" -> {
          val resolvedValue = value.ifBlank { primaryText }.ifBlank { summary }.trim()
          if (resolvedValue.isBlank()) {
            null
          } else {
            A2uiCard.FactCallout(
              title = cleanTitle.ifBlank { "Key fact" },
              value = resolvedValue,
              subtitle = subtitle.ifBlank { secondaryText }.trim(),
              citations = positiveCitations,
            )
          }
        }
        "timeline" -> {
          val timelineItems = items.mapNotNull { item ->
            val dateLabel = item.dateLabel.ifBlank { item.label }.trim()
            val itemTitle = item.title.ifBlank { item.value }.trim()
            val isoDate = normalizeIsoDate(item.isoDate ?: item.extra)
            when {
              dateLabel.isNotBlank() && itemTitle.isNotBlank() -> A2uiTimelineItem(
                dateLabel = dateLabel,
                title = itemTitle,
                isoDate = isoDate,
                detail = item.detail.trim(),
              )
              dateLabel.isNotBlank() && isoDate != null -> A2uiTimelineItem(
                dateLabel = isoDate,
                title = dateLabel,
                isoDate = isoDate,
                detail = item.detail.trim(),
              )
              else -> null
            }
          }
          if (timelineItems.isEmpty()) {
            toSummaryCardOrNull(cleanTitle, positiveCitations)
          } else {
            A2uiCard.Timeline(
              title = cleanTitle.ifBlank { "Key dates" },
              items = timelineItems,
              citations = positiveCitations,
            )
          }
        }
        "comparison", "comparison_table" -> {
          val comparisonRows = if (rows.isNotEmpty()) {
            rows.mapNotNull { row ->
              val label = row.label.trim()
              val valueA = row.valueA.trim()
              val valueB = row.valueB.trim()
              if (label.isBlank() || (valueA.isBlank() && valueB.isBlank())) {
                null
              } else {
                A2uiComparisonRow(label = label, valueA = valueA, valueB = valueB)
              }
            }
          } else {
            items.mapNotNull { item ->
              val label = item.label.trim()
              val valueA = item.value.trim()
              val valueB = item.extra?.trim().orEmpty()
              if (label.isBlank() || (valueA.isBlank() && valueB.isBlank())) {
                null
              } else {
                A2uiComparisonRow(label = label, valueA = valueA, valueB = valueB)
              }
            }
          }
          if (comparisonRows.isEmpty()) {
            toSummaryCardOrNull(cleanTitle, positiveCitations)
          } else {
            A2uiCard.ComparisonTable(
              title = cleanTitle.ifBlank { "Comparison" },
              columnA = columnA.ifBlank { secondaryText }.trim().ifBlank { "Version A" },
              columnB = columnB.ifBlank { tertiaryText }.trim().ifBlank { "Version B" },
              rows = comparisonRows,
              citations = positiveCitations,
            )
          }
        }
        else -> toSummaryCardOrNull(cleanTitle, positiveCitations)
      }
    }

    private fun toSummaryCardOrNull(cleanTitle: String, positiveCitations: List<Int>): A2uiCard.Summary? {
      val resolvedSummary = summary.ifBlank { primaryText }.trim()
      val resolvedHighlights = if (highlights.isNotEmpty()) {
        highlights.map { it.trim() }.filter { it.isNotEmpty() }
      } else {
        items.mapNotNull { item ->
          val label = item.label.trim()
          val itemValue = item.value.trim()
          when {
            label.isBlank() -> null
            itemValue.isNotBlank() -> "$label: $itemValue"
            else -> label
          }
        }
      }
      return if (resolvedSummary.isBlank() && resolvedHighlights.isEmpty()) {
        null
      } else {
        A2uiCard.Summary(
          title = cleanTitle,
          summary = resolvedSummary,
          highlights = resolvedHighlights,
          citations = positiveCitations,
        )
      }
    }
  }

  @Serializable
  private data class FallbackAskItemDto(
    val label: String = "",
    val value: String = "",
    val extra: String? = null,
    val dateLabel: String = "",
    val title: String = "",
    val isoDate: String? = null,
    val detail: String = "",
  )

  @Serializable
  private data class FallbackAskRowDto(val label: String = "", val valueA: String = "", val valueB: String = "")

  companion object {
    private const val LOG_TAG = "DocumentAskRepository"
    const val MAX_PROMPT_CHARS = 8_000
    internal const val ASK_MAX_OUTPUT_TOKENS = 768
    private const val DEFAULT_PLAIN_TEXT_MAX_TOKENS = 256
    private const val MAX_ACTIONS_PER_CARD = 3
    private const val MAX_QUESTION_CHARS = 500
    private const val MAX_CHUNK_CHARS = 900
    private const val MAX_CITATION_EXCERPT_CHARS = 600
    private const val MAX_COMPARE_DOC_CHARS = 3_200
    private const val MAX_COMPARE_PAGES = 10
    private const val MAX_LABEL_DOCS = 6
    private const val MAX_LABEL_EXCERPTS = 4
    private const val MAX_LABEL_CHARS = 48
    private const val MIN_APPEND_CHARS = 40
    private const val UNREADABLE_ANSWER_FALLBACK =
      "Could not format the answer from your matching files. Open the cited files below to read the exact text."

    // Matches single ([1]) and multi-citation brackets ([1, 2], [1, 3, 4]).
    private val CITATION_BRACKET_REGEX = Regex("\\[(\\d+(?:\\s*,\\s*\\d+)*)]")
    private val RAW_JSON_KEY_REGEX = Regex("\"(?:answer|cards|kind)\"\\s*:")
  }
}

internal val StructuredAskResult.logName: String
  get() = when (this) {
    is StructuredAskResult.Success -> "Success"
    StructuredAskResult.Unsupported -> "Unsupported"
    StructuredAskResult.Failed -> "Failed"
  }
