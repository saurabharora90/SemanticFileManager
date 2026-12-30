package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class InsightId(val value: String) {
  init {
    require(value.isNotBlank()) { "InsightId value must not be blank." }
  }
}

@Serializable
enum class InsightStatus {
  NEW,
  SEEN,
  DONE,
  DISMISSED,
}

@Serializable
enum class DuplicateKind {
  EXACT,
  NEAR,
  VERSION_CHAIN,
}

@Serializable
data class DuplicateGroup(
  val kind: DuplicateKind,
  val suggestedKeepId: DocumentId,
  val members: List<DocumentMetadata>,
  val similarity: Float = 1.0f,
) {
  init {
    require(members.size >= 2) { "DuplicateGroup requires at least 2 members (got ${members.size})." }
    require(members.any { it.id == suggestedKeepId }) {
      "suggestedKeepId (${suggestedKeepId.relativePath}) must be present in members."
    }
    require(similarity in 0f..1f) { "similarity must be within 0..1 (got $similarity)." }
  }

  /** Total bytes that would be freed by trashing every member except [suggestedKeepId]. */
  val reclaimableBytes: Long
    get() = members.filter { it.id != suggestedKeepId }.sumOf { it.sizeBytes }
}

@Serializable
data class Dossier(
  val id: String,
  val name: String,
  val documentIds: List<DocumentId>,
  val isPinned: Boolean = false,
  val isUserRenamed: Boolean = false,
  val isLlmLabeled: Boolean = false,
  val enrichmentAttempted: Boolean = false,
) {
  init {
    require(id.isNotBlank()) { "Dossier id must not be blank." }
    require(name.isNotBlank()) { "Dossier name must not be blank." }
    require(documentIds.isNotEmpty()) { "Dossier must contain at least one document." }
  }
}

@Serializable
sealed interface Insight {
  val id: InsightId
  val status: InsightStatus
  val documentIds: List<DocumentId>
  val createdAtEpochMillis: Long
  val notifiedAtEpochMillis: Long?

  @Serializable
  data class Deadline(
    override val id: InsightId,
    override val status: InsightStatus,
    override val documentIds: List<DocumentId>,
    override val createdAtEpochMillis: Long,
    override val notifiedAtEpochMillis: Long? = null,
    val title: String,
    val dueDateIso: String,
    val contextSnippet: String,
    val pageNumber: Int? = null,
  ) : Insight {
    init {
      require(documentIds.isNotEmpty()) { "Deadline insight must reference at least one document." }
      require(title.isNotBlank()) { "Deadline title must not be blank." }
      require(dueDateIso.isNotBlank()) { "Deadline dueDateIso must not be blank." }
      require(pageNumber == null || pageNumber >= 1) {
        "Deadline pageNumber must be 1-based (got $pageNumber)."
      }
    }
  }

  @Serializable
  data class Duplicate(
    override val id: InsightId,
    override val status: InsightStatus,
    override val createdAtEpochMillis: Long,
    override val notifiedAtEpochMillis: Long? = null,
    val group: DuplicateGroup,
  ) : Insight {
    override val documentIds: List<DocumentId>
      get() = group.members.map { it.id }
  }

  @Serializable
  data class StorageSavings(
    override val id: InsightId,
    override val status: InsightStatus,
    override val documentIds: List<DocumentId>,
    override val createdAtEpochMillis: Long,
    override val notifiedAtEpochMillis: Long? = null,
    val reclaimableBytes: Long,
    val duplicateGroupCount: Int,
    val staleFileCount: Int,
  ) : Insight {
    init {
      require(reclaimableBytes >= 0L) { "reclaimableBytes must be non-negative." }
      require(duplicateGroupCount >= 0) { "duplicateGroupCount must be non-negative." }
      require(staleFileCount >= 0) { "staleFileCount must be non-negative." }
    }
  }

  @Serializable
  data class VersionDiff(
    override val id: InsightId,
    override val status: InsightStatus,
    override val createdAtEpochMillis: Long,
    override val notifiedAtEpochMillis: Long? = null,
    val previousDocumentId: DocumentId,
    val latestDocumentId: DocumentId,
    val changedTermsCount: Int,
    val summary: String,
  ) : Insight {
    init {
      require(previousDocumentId != latestDocumentId) {
        "VersionDiff requires two distinct documents."
      }
      require(changedTermsCount >= 0) { "changedTermsCount must be non-negative." }
      require(summary.isNotBlank()) { "VersionDiff summary must not be blank." }
    }

    override val documentIds: List<DocumentId>
      get() = listOf(previousDocumentId, latestDocumentId)
  }

  @Serializable
  data class Bill(
    override val id: InsightId,
    override val status: InsightStatus,
    override val documentIds: List<DocumentId>,
    override val createdAtEpochMillis: Long,
    override val notifiedAtEpochMillis: Long? = null,
    val title: String,
    val amountCents: Long,
    val currencyCode: String,
    val dueDateIso: String? = null,
    val percentChangeFromPrevious: Double? = null,
  ) : Insight {
    init {
      require(documentIds.isNotEmpty()) { "Bill insight must reference at least one document." }
      require(title.isNotBlank()) { "Bill title must not be blank." }
      require(amountCents >= 0L) { "Bill amountCents must be non-negative." }
      require(currencyCode.length == 3) { "currencyCode must be a 3-letter ISO code." }
    }
  }
}
