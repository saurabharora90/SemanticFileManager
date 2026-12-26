package dev.bongballe.data.llm

import dev.bongballe.libs.model.SearchHit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withContext

/**
 * Tier 2 on-device LLM service for grounded Ask RAG, overnight Living Dossier naming, and
 * document version comparisons. Degrades gracefully when Tier 2 hardware or model weights are
 * unavailable.
 */
interface OnDeviceLlmService {
  suspend fun checkAvailability(): LlmAvailability

  suspend fun answerQuestion(query: String, hits: List<SearchHit>): AskAnswer

  suspend fun refineDossierName(
    currentName: String,
    documentSnippets: List<Pair<String, String>>,
  ): String

  suspend fun compareDocuments(
    previousName: String,
    previousText: String,
    latestName: String,
    latestText: String,
  ): DocumentComparison
}

internal class DefaultOnDeviceLlmService(private val engine: LlmEngine, private val ioContext: CoroutineContext) :
  OnDeviceLlmService {

  override suspend fun checkAvailability(): LlmAvailability =
    withContext(ioContext) { engine.checkAvailability() }

  override suspend fun answerQuestion(query: String, hits: List<SearchHit>): AskAnswer =
    withContext(ioContext) {
      if (query.isBlank() || hits.isEmpty()) {
        return@withContext AskAnswer(
          answerText = NO_CONTEXT_ANSWER,
          citations = emptyList(),
          isGrounded = false,
        )
      }
      val (prompt, availableCitations) = PromptTemplates.buildAskPrompt(query, hits)
      val raw = tryGenerate(prompt) ?: return@withContext AskAnswer(
        answerText = UNAVAILABLE_ANSWER,
        citations = emptyList(),
        isGrounded = false,
      )
      val cited = PromptTemplates.extractCitedSources(raw, availableCitations)
      AskAnswer(
        answerText = raw,
        citations = cited,
        isGrounded = cited.isNotEmpty(),
      )
    }

  override suspend fun refineDossierName(
    currentName: String,
    documentSnippets: List<Pair<String, String>>,
  ): String =
    withContext(ioContext) {
      if (documentSnippets.isEmpty()) return@withContext currentName
      val prompt = PromptTemplates.buildDossierNamingPrompt(documentSnippets)
      val raw = tryGenerate(prompt) ?: return@withContext currentName
      PromptTemplates.sanitizeDossierName(raw, fallback = currentName)
    }

  override suspend fun compareDocuments(
    previousName: String,
    previousText: String,
    latestName: String,
    latestText: String,
  ): DocumentComparison =
    withContext(ioContext) {
      if (previousText.isBlank() && latestText.isBlank()) {
        return@withContext DocumentComparison(
          summary = "Both documents have no extractable text to compare.",
          keyChanges = emptyList(),
        )
      }
      val prompt = PromptTemplates.buildComparisonPrompt(
        previousName = previousName,
        previousText = previousText,
        latestName = latestName,
        latestText = latestText,
      )
      val raw = tryGenerate(prompt) ?: return@withContext DocumentComparison(
        summary = UNAVAILABLE_ANSWER,
        keyChanges = emptyList(),
      )
      PromptTemplates.parseComparison(raw)
    }

  private suspend fun tryGenerate(prompt: String): String? =
    try {
      engine.generate(prompt).takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      null
    }

  private companion object {
    const val NO_CONTEXT_ANSWER = "I could not find relevant documents to answer that question."
    const val UNAVAILABLE_ANSWER = "On-device AI answers are not available on this device yet."
  }
}
