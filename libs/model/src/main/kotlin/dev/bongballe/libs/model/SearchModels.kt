package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

@Serializable
data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
  init {
    require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
      "NormalizedRect coordinates must be within 0..1 (got [$left, $top, $right, $bottom])."
    }
    require(left <= right && top <= bottom) {
      "NormalizedRect must have left <= right and top <= bottom (got [$left, $top, $right, $bottom])."
    }
  }
}

@Serializable
data class TextBox(val text: String, val bounds: NormalizedRect) {
  init {
    require(text.isNotBlank()) { "TextBox text must not be blank." }
  }
}

@Serializable
data class DocumentPage(val pageNumber: Int, val text: String, val textBoxes: List<TextBox> = emptyList()) {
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
