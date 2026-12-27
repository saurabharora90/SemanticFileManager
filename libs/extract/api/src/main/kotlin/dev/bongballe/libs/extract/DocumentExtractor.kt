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
}
