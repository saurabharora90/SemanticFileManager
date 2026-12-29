package dev.bongballe.libs.extract

import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import java.io.File

interface DocumentExtractor {
  suspend fun pageCount(file: File, type: DocumentType): Int

  /**
   * Extracts 1-based [DocumentPage]s from [file]. When [pageRange] is provided, only pages
   * intersecting that 1-based inclusive range are opened and returned.
   */
  suspend fun extractPages(
    file: File,
    type: DocumentType,
    pageRange: IntRange? = null,
  ): List<DocumentPage>

  /**
   * Extracts 1-based [DocumentPage]s from [file], optionally disabling on-device OCR for images
   * and scanned PDF pages while still extracting native text from digital documents.
   */
  suspend fun extractPages(
    file: File,
    type: DocumentType,
    pageRange: IntRange? = null,
    ocrEnabled: Boolean,
  ): List<DocumentPage> = extractPages(file = file, type = type, pageRange = pageRange)

  /**
   * Returns a single 1-based [DocumentPage] populated with OCR word/line [dev.bongballe.libs.model.TextBox]
   * coordinates for Share Clean redaction, rendering digital PDF pages on demand when native text
   * extraction does not provide word bounds.
   */
  suspend fun extractPageLayoutForRedaction(
    file: File,
    type: DocumentType,
    pageNumber: Int,
  ): DocumentPage? = null
}

/**
 * Thrown when an on-device ML Kit OCR model is not ready or fails during extraction so background
 * indexers can leave the document as `PENDING` instead of caching an empty or degraded result.
 */
class OcrUnavailableException(message: String, val scriptName: String, cause: Throwable? = null) :
  RuntimeException(message, cause)
