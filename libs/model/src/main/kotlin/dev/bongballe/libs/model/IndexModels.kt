package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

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
  data class Indexing(val processedCount: Int, val totalCount: Int, val currentDocumentName: String? = null) :
    IndexProgress {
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
  data class Completed(val indexedCount: Int, val skippedCount: Int, val removedCount: Int) : IndexProgress {
    init {
      require(indexedCount >= 0) { "indexedCount must be non-negative." }
      require(skippedCount >= 0) { "skippedCount must be non-negative." }
      require(removedCount >= 0) { "removedCount must be non-negative." }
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
 * Snapshot of the index configuration and MediaStore watermark used to detect when a full re-index
 * is required (for example, after an embedding model or vector dimension change).
 */
@Serializable
data class IndexFingerprint(
  val indexVersion: Int,
  val embedderSignature: String,
  val embeddingDimension: Int,
  val mediaStoreVersion: String? = null,
  val lastMediaStoreGeneration: Long = 0L,
) {
  init {
    require(indexVersion >= 1) { "indexVersion must be >= 1." }
    require(embedderSignature.isNotBlank()) { "embedderSignature must not be blank." }
    require(embeddingDimension >= 1) { "embeddingDimension must be >= 1." }
    require(lastMediaStoreGeneration >= 0L) { "lastMediaStoreGeneration must be non-negative." }
  }

  fun requiresReindexComparedTo(other: IndexFingerprint): Boolean =
    indexVersion != other.indexVersion ||
      embedderSignature != other.embedderSignature ||
      embeddingDimension != other.embeddingDimension ||
      (mediaStoreVersion != null && other.mediaStoreVersion != null && mediaStoreVersion != other.mediaStoreVersion)
}
