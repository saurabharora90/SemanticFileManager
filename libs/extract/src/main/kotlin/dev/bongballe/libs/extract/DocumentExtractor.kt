package dev.bongballe.libs.extract

import androidx.annotation.VisibleForTesting
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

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

  companion object {
    @VisibleForTesting
    fun create(ioContext: CoroutineContext): DocumentExtractor =
      DefaultDocumentExtractor(
        pdfExtractor = PdfTextExtractor(NoOpOcrRecognizer),
        docxExtractor = DocxTextExtractor(),
        plainTextExtractor = PlainTextExtractor(),
        imageExtractor = ImageTextExtractor(NoOpOcrRecognizer),
        ioContext = ioContext,
      )
  }
}

@ContributesBinding(AppScope::class)
@Inject
internal class DefaultDocumentExtractor(
  private val pdfExtractor: PdfTextExtractor,
  private val docxExtractor: DocxTextExtractor,
  private val plainTextExtractor: PlainTextExtractor,
  private val imageExtractor: ImageTextExtractor,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : DocumentExtractor {

  override suspend fun pageCount(file: File, type: DocumentType): Int =
    withContext(ioContext) {
      when (type) {
        DocumentType.PDF -> pdfExtractor.pageCount(file)
        DocumentType.DOCX, DocumentType.TEXT, DocumentType.MARKDOWN, DocumentType.IMAGE -> 1
        DocumentType.OTHER -> throw UnsupportedOperationException("Unsupported document type: $type")
      }
    }

  override suspend fun extractPages(
    file: File,
    type: DocumentType,
    pageRange: IntRange?,
  ): List<DocumentPage> =
    withContext(ioContext) {
      when (type) {
        DocumentType.PDF -> pdfExtractor.extractPages(file, pageRange)
        DocumentType.DOCX -> docxExtractor.extractPages(file, pageRange)
        DocumentType.TEXT, DocumentType.MARKDOWN -> plainTextExtractor.extractPages(file, pageRange)
        DocumentType.IMAGE -> imageExtractor.extractPages(file, pageRange)
        DocumentType.OTHER -> throw UnsupportedOperationException("Unsupported document type: $type")
      }
    }
}
