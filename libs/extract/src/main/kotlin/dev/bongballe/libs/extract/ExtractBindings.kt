package dev.bongballe.libs.extract

import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext

@ContributesTo(AppScope::class)
@BindingContainer
object ExtractBindings {

  @Provides
  @SingleIn(AppScope::class)
  fun provideDocumentExtractor(
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ): DocumentExtractor {
    val ocrRecognizer = MlKitOcrRecognizer()
    return DefaultDocumentExtractor(
      pdfExtractor = PdfTextExtractor(ocrRecognizer),
      docxExtractor = DocxTextExtractor(),
      plainTextExtractor = PlainTextExtractor(),
      imageExtractor = ImageTextExtractor(ocrRecognizer),
      ioContext = ioContext,
    )
  }
}
