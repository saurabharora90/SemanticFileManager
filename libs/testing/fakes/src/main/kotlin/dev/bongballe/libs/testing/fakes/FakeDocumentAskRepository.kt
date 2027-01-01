package dev.bongballe.libs.testing.fakes

import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.LlmAvailability

open class FakeDocumentAskRepository(
  var availability: LlmAvailability = LlmAvailability.Unavailable("Not available in test"),
  var preparedAvailability: LlmAvailability = availability,
  var suggestedLabel: String? = null,
) : DocumentAskRepository {
  var checkAvailabilityCalls = 0
  var prepareModelCalls = 0
  var askCalls = 0

  override suspend fun checkAvailability(): LlmAvailability {
    checkAvailabilityCalls++
    return availability
  }

  override suspend fun prepareModel(): LlmAvailability {
    prepareModelCalls++
    return preparedAvailability
  }

  override suspend fun ask(
    question: String,
    dossierId: String?,
    maxContextChunks: Int,
  ): AskAnswer {
    askCalls++
    return AskAnswer(
      answer = "Answer to $question",
      citations = emptyList(),
      isGrounded = false,
    )
  }

  override suspend fun compareVersions(previousId: DocumentId, latestId: DocumentId): DocumentComparison =
    DocumentComparison(
      previousDocumentId = previousId,
      latestDocumentId = latestId,
      summary = "Comparison",
      keyChanges = emptyList(),
      citations = emptyList(),
    )

  override suspend fun suggestDossierLabel(documentTitles: List<String>, excerpts: List<String>): String? =
    suggestedLabel
}
