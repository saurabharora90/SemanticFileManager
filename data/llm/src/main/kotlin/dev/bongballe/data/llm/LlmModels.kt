package dev.bongballe.data.llm

import dev.bongballe.libs.model.DocumentId

sealed interface LlmAvailability {
  data class Available(val modelName: String) : LlmAvailability
  data object Downloadable : LlmAvailability
  data class Unavailable(val reason: String) : LlmAvailability
}

data class Citation(val index: Int, val documentId: DocumentId, val displayName: String, val pageNumber: Int?) {
  init {
    require(index >= 1) { "Citation index must be 1-based (got $index)." }
  }
}

data class AskAnswer(val answerText: String, val citations: List<Citation>, val isGrounded: Boolean)

data class DocumentComparison(val summary: String, val keyChanges: List<String>)
