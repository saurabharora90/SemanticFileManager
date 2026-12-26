package dev.bongballe.libs.redact

import dev.bongballe.libs.model.DocumentPage

/**
 * Offline PII entity detector that maps sensitive spans onto OCR [DocumentPage.textBoxes].
 */
interface PiiEntityDetector {
  suspend fun detect(page: DocumentPage): List<RedactionRegion>
}
