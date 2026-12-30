package dev.bongballe.data.llm

import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.LlmAvailability

/**
 * High-level grounded RAG repository for asking questions across local documents, comparing
 * document versions, and generating concise dossier labels.
 */
interface DocumentAskRepository {
  suspend fun checkAvailability(): LlmAvailability

  suspend fun prepareModel(): LlmAvailability

  suspend fun ask(
    question: String,
    dossierId: String? = null,
    maxContextChunks: Int = DEFAULT_MAX_CONTEXT_CHUNKS,
  ): AskAnswer

  suspend fun compareVersions(
    previousId: DocumentId,
    latestId: DocumentId,
  ): DocumentComparison

  suspend fun suggestDossierLabel(
    documentTitles: List<String>,
    excerpts: List<String>,
  ): String?

  companion object {
    const val DEFAULT_MAX_CONTEXT_CHUNKS = 6
  }
}
