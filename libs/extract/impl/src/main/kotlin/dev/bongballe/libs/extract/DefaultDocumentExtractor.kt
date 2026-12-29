package dev.bongballe.libs.extract

import android.content.Context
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

@ContributesBinding(AppScope::class)
class DefaultDocumentExtractor
internal constructor(
  private val pdfExtractor: PdfTextExtractor,
  private val docxExtractor: DocxTextExtractor,
  private val plainTextExtractor: PlainTextExtractor,
  private val imageExtractor: ImageTextExtractor,
  private val ioContext: CoroutineContext,
) : DocumentExtractor {

  @Inject
  constructor(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    ocrRecognizer = MlKitOcrRecognizer(context),
    ioContext = ioContext,
  )

  @VisibleForTesting
  constructor(ioContext: CoroutineContext) : this(
    ocrRecognizer = MlKitOcrRecognizer(
      localesProvider = ::defaultDeviceLocales,
      clientFactory = ::createMlKitClient,
    ),
    ioContext = ioContext,
  )

  private constructor(
    ocrRecognizer: OcrRecognizer,
    ioContext: CoroutineContext,
  ) : this(
    pdfExtractor = PdfTextExtractor(ocrRecognizer),
    docxExtractor = DocxTextExtractor(),
    plainTextExtractor = PlainTextExtractor(),
    imageExtractor = ImageTextExtractor(ocrRecognizer),
    ioContext = ioContext,
  )

  override suspend fun pageCount(file: File, type: DocumentType): Int =
    withContext(ioContext) {
      when (type) {
        DocumentType.PDF -> pdfExtractor.pageCount(file)
        DocumentType.DOCX,
        DocumentType.TEXT,
        DocumentType.MARKDOWN,
        DocumentType.IMAGE,
        -> 1
        DocumentType.OTHER -> throw UnsupportedOperationException("Unsupported document type: $type")
      }
    }

  override suspend fun extractPages(
    file: File,
    type: DocumentType,
    pageRange: IntRange?,
  ): List<DocumentPage> = extractPages(file = file, type = type, pageRange = pageRange, ocrEnabled = true)

  override suspend fun extractPages(
    file: File,
    type: DocumentType,
    pageRange: IntRange?,
    ocrEnabled: Boolean,
  ): List<DocumentPage> =
    withContext(ioContext) {
      when (type) {
        DocumentType.PDF -> pdfExtractor.extractPages(file, pageRange, ocrEnabled = ocrEnabled)
        DocumentType.DOCX -> docxExtractor.extractPages(file, pageRange)
        DocumentType.TEXT,
        DocumentType.MARKDOWN,
        -> plainTextExtractor.extractPages(file, pageRange)
        DocumentType.IMAGE -> if (ocrEnabled) {
          imageExtractor.extractPages(file, pageRange, allowScriptFallback = false)
        } else {
          emptyList()
        }
        DocumentType.OTHER -> throw UnsupportedOperationException("Unsupported document type: $type")
      }
    }

  override suspend fun extractPageLayoutForRedaction(
    file: File,
    type: DocumentType,
    pageNumber: Int,
  ): DocumentPage? =
    withContext(ioContext) {
      when (type) {
        DocumentType.PDF -> pdfExtractor.extractPageLayoutForRedaction(file, pageNumber)
        DocumentType.IMAGE -> imageExtractor.extractPages(
          file,
          pageRange = pageNumber..pageNumber,
          allowScriptFallback = true,
        ).firstOrNull()
        else -> extractPages(file, type, pageRange = pageNumber..pageNumber).firstOrNull()
      }
    }
}
