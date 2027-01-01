package dev.bongballe.libs.extract

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PdfTextExtractorTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val noOpOcr = object : OcrRecognizer {
    override suspend fun recognize(
      bitmap: android.graphics.Bitmap,
      allowScriptFallback: Boolean,
      recycleBitmap: Boolean,
    ): OcrResult = OcrResult.EMPTY
  }

  private val stubBackend = object : PdfDocumentBackend {
    override fun pageCount(file: File): Int = 3
    override suspend fun extractPages(
      file: File,
      pageRange: IntRange?,
      ocrRecognizer: OcrRecognizer,
      ocrEnabled: Boolean,
    ): List<DocumentPage> = emptyList()

    override suspend fun renderAndOcrPage(
      file: File,
      pageNumber: Int,
      ocrRecognizer: OcrRecognizer,
    ): DocumentPage? = null
  }

  @Test
  fun missingPdf_throwsFileNotFoundExceptionBeforeCallingBackend() {
    val extractor = PdfTextExtractor(noOpOcr, stubBackend)
    val missing = File(tempFolder.root, "missing.pdf")

    assertThrows(FileNotFoundException::class.java) {
      extractor.pageCount(missing)
    }
    assertThrows(FileNotFoundException::class.java) {
      runBlocking { extractor.extractPages(missing) }
    }
  }

  @Test
  fun clampPageRange_handlesBatchingAndEdgeCases() {
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 0, requested = null)).isEmpty()
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = null)).isEqualTo(1..10)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 600, requested = 1..25)).isEqualTo(1..25)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 600, requested = 576..625)).isEqualTo(576..600)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = -3..4)).isEqualTo(1..4)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = 11..20)).isEmpty()
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = IntRange.EMPTY)).isEmpty()
  }

  @Test
  fun computeRenderDimensions_scalesAndCapsAtMaxDimension() {
    assertThat(PdfTextExtractor.computeRenderDimensions(600, 800)).isEqualTo(1200 to 1600)
    assertThat(PdfTextExtractor.computeRenderDimensions(1200, 2400)).isEqualTo(1024 to 2048)
    assertThat(PdfTextExtractor.computeRenderDimensions(0, 500)).isEqualTo(0 to 0)
  }
}
