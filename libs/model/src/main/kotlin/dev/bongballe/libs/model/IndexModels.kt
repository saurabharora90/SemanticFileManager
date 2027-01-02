package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

@Serializable
enum class IndexSyncMode {
  IMMEDIATE,
  FULL,
}

@Serializable
sealed interface IndexProgress {
  @Serializable data object Idle : IndexProgress

  @Serializable
  data class Scanning(val discoveredCount: Int = 0) : IndexProgress {
    init {
      require(discoveredCount >= 0) { "discoveredCount must be non-negative." }
    }
  }

  @Serializable
  data class Indexing(
    val processedCount: Int,
    val totalCount: Int,
    val currentDocumentName: String? = null,
    val isFullMediaPass: Boolean = false,
  ) : IndexProgress {
    init {
      require(processedCount >= 0) { "processedCount must be non-negative." }
      require(totalCount >= 0) { "totalCount must be non-negative." }
      require(processedCount <= totalCount) {
        "processedCount ($processedCount) must not exceed totalCount ($totalCount)."
      }
    }

    val fraction: Float
      get() = if (totalCount == 0) 1f else processedCount.toFloat() / totalCount.toFloat()
  }

  @Serializable
  data class Completed(
    val indexedCount: Int,
    val skippedCount: Int,
    val removedCount: Int,
    val deferredCameraCount: Int = 0,
    val pendingOcrModelCount: Int = 0,
    val isInitialIndex: Boolean = false,
  ) : IndexProgress {
    init {
      require(indexedCount >= 0) { "indexedCount must be non-negative." }
      require(skippedCount >= 0) { "skippedCount must be non-negative." }
      require(removedCount >= 0) { "removedCount must be non-negative." }
      require(deferredCameraCount >= 0) { "deferredCameraCount must be non-negative." }
      require(pendingOcrModelCount >= 0) { "pendingOcrModelCount must be non-negative." }
    }
  }

  @Serializable
  data class Failed(val message: String) : IndexProgress {
    init {
      require(message.isNotBlank()) { "Failure message must not be blank." }
    }
  }
}

/**
 * Snapshot of the index configuration used to detect when a full re-index is required (for
 * example, after an index schema upgrade, embedding model change, or switching between keyword-only
 * and semantic embedding modes).
 */
@Serializable
data class IndexFingerprint(
  val indexVersion: Int,
  val embedderSignature: String? = null,
  val embeddingDimension: Int = 0,
  val dossierVersion: Int = 1,
  val insightVersion: Int = 1,
  val isComplete: Boolean = true,
) {
  init {
    require(indexVersion >= 1) { "indexVersion must be >= 1." }
    require(embeddingDimension >= 0) { "embeddingDimension must be non-negative." }
    require(dossierVersion >= 1) { "dossierVersion must be >= 1." }
    require(insightVersion >= 1) { "insightVersion must be >= 1." }
    require((embedderSignature == null) == (embeddingDimension == 0)) {
      "embedderSignature and embeddingDimension must both be unset (keyword-only) or both set."
    }
    require(embedderSignature == null || embedderSignature.isNotBlank()) {
      "embedderSignature must not be blank when set."
    }
  }

  fun requiresReindexComparedTo(other: IndexFingerprint): Boolean =
    indexVersion != other.indexVersion ||
      embedderSignature != other.embedderSignature ||
      embeddingDimension != other.embeddingDimension

  fun requiresDossierRefreshComparedTo(other: IndexFingerprint): Boolean =
    dossierVersion != other.dossierVersion

  fun requiresInsightRefreshComparedTo(other: IndexFingerprint): Boolean =
    insightVersion != other.insightVersion
}

/**
 * Operational snapshot of the local ObjectBox index surfaced in Settings -> Index inspector.
 */
@Serializable
data class IndexStats(
  val totalDocumentCount: Int = 0,
  val indexedDocumentCount: Int = 0,
  val metadataOnlyCount: Int = 0,
  val pendingCameraCount: Int = 0,
  val pendingOcrModelCount: Int = 0,
  val failedDocumentCount: Int = 0,
  val totalChunkCount: Long = 0L,
  val dossierCount: Int = 0,
  val activeInsightCount: Int = 0,
  val indexSizeBytes: Long = 0L,
  val embedderSignature: String? = null,
) {
  init {
    require(totalDocumentCount >= 0) { "totalDocumentCount must be non-negative." }
    require(indexedDocumentCount >= 0) { "indexedDocumentCount must be non-negative." }
    require(metadataOnlyCount >= 0) { "metadataOnlyCount must be non-negative." }
    require(pendingCameraCount >= 0) { "pendingCameraCount must be non-negative." }
    require(pendingOcrModelCount >= 0) { "pendingOcrModelCount must be non-negative." }
    require(failedDocumentCount >= 0) { "failedDocumentCount must be non-negative." }
    require(totalChunkCount >= 0L) { "totalChunkCount must be non-negative." }
    require(dossierCount >= 0) { "dossierCount must be non-negative." }
    require(activeInsightCount >= 0) { "activeInsightCount must be non-negative." }
    require(indexSizeBytes >= 0L) { "indexSizeBytes must be non-negative." }
  }
}
