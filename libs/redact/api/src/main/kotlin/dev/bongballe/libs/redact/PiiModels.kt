package dev.bongballe.libs.redact

import dev.bongballe.libs.model.NormalizedRect

enum class PiiKind {
  SSN,
  CREDIT_CARD,
  EMAIL,
  PHONE,
  ACCOUNT_OR_ROUTING,
  NATIONAL_ID,
  ADDRESS,
}

data class RedactionRegion(
  val pageNumber: Int,
  val bounds: NormalizedRect,
  val kind: PiiKind? = null,
  val matchedText: String? = null,
  val enabled: Boolean = true,
  val groupId: String? = null,
) {
  init {
    require(pageNumber >= 1) { "pageNumber must be 1-based (got $pageNumber)." }
  }
}

data class WatermarkConfig(val text: String, val alpha: Int = DEFAULT_ALPHA) {
  init {
    require(text.isNotBlank()) { "Watermark text must not be blank." }
    require(alpha in 1..255) { "Watermark alpha must be in 1..255 (got $alpha)." }
  }

  companion object {
    const val DEFAULT_ALPHA = 56
  }
}
