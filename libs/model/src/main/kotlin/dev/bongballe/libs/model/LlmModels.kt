package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

/**
 * Runtime availability state of the on-device Tier-2 LLM engine (LiteRT-LM / Gemma 4 E2B).
 */
@Serializable
sealed interface LlmAvailability {
  @Serializable
  data class Ready(val modelName: String, val backend: String) : LlmAvailability

  @Serializable
  data class ModelNotInstalled(val expectedPath: String) : LlmAvailability

  @Serializable
  data class DeviceUnsupported(val reason: String) : LlmAvailability

  @Serializable
  data class Error(val reason: String) : LlmAvailability
}

@Serializable
data class Citation(
  val index: Int,
  val documentId: DocumentId,
  val displayName: String,
  val pageNumber: Int? = null,
  val excerpt: String,
) {
  init {
    require(index >= 1) { "Citation index must be 1-based (got $index)." }
    require(displayName.isNotBlank()) { "Citation displayName must not be blank." }
    require(pageNumber == null || pageNumber >= 1) {
      "Citation pageNumber must be 1-based (got $pageNumber)."
    }
  }
}

/**
 * Structured A2UI-lite actions that the UI layer can render as interactive chips/buttons on LLM
 * answer cards without free-form HTML/script execution.
 */
@Serializable
sealed interface A2uiAction {
  val label: String

  @Serializable
  data class OpenDocument(val documentId: DocumentId, val pageNumber: Int? = null, override val label: String) :
    A2uiAction

  @Serializable
  data class RedactAndShare(val documentId: DocumentId, override val label: String) : A2uiAction

  @Serializable
  data class CompareDocuments(
    val previousDocumentId: DocumentId,
    val latestDocumentId: DocumentId,
    override val label: String,
  ) : A2uiAction

  @Serializable
  data class AddDeadlineReminder(
    val title: String,
    val dueDateIso: String,
    val documentId: DocumentId,
    override val label: String,
  ) : A2uiAction
}

@Serializable
data class A2uiCard(
  val title: String,
  val summary: String,
  val highlights: List<String> = emptyList(),
  val citations: List<Int> = emptyList(),
  val actions: List<A2uiAction> = emptyList(),
)

@Serializable
data class AskUiResponse(val answer: String, val cards: List<A2uiCard> = emptyList())

@Serializable
data class AskAnswer(
  val answer: String,
  val citations: List<Citation>,
  val cards: List<A2uiCard> = emptyList(),
  val isGrounded: Boolean,
  val errorReason: String? = null,
)

@Serializable
data class DocumentComparison(
  val previousDocumentId: DocumentId,
  val latestDocumentId: DocumentId,
  val summary: String,
  val keyChanges: List<String>,
  val citations: List<Citation>,
  val errorReason: String? = null,
)
