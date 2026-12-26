package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

@Serializable
data class DocumentPage(val pageNumber: Int, val text: String) {
  init {
    require(pageNumber >= 1) { "pageNumber must be 1-based (got $pageNumber)." }
  }
}

@Serializable
data class DocumentChunk(val documentId: DocumentId, val pageNumber: Int, val chunkIndex: Int, val text: String) {
  init {
    require(pageNumber >= 1) { "pageNumber must be 1-based (got $pageNumber)." }
    require(chunkIndex >= 0) { "chunkIndex must be non-negative (got $chunkIndex)." }
    require(text.isNotBlank()) { "Chunk text must not be blank." }
  }
}

@Serializable
data class SearchHit(
  val documentId: DocumentId,
  val displayName: String,
  val pageNumber: Int,
  val snippet: String,
  val score: Float,
  val semanticScore: Float = 0f,
  val keywordScore: Float = 0f,
) {
  init {
    require(displayName.isNotBlank()) { "displayName must not be blank." }
    require(pageNumber >= 1) { "pageNumber must be 1-based (got $pageNumber)." }
  }
}
