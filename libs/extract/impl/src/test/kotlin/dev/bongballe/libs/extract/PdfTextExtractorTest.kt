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
    override suspend fun recognize(bitmap: android.graphics.Bitmap, allowScriptFallback: Boolean): OcrResult =
      OcrResult.EMPTY
  }

  private class FakePdfBackend(private val pages: List<String>) : PdfDocumentBackend {
    override fun pageCount(file: File): Int = pages.size

    override suspend fun extractPages(
      file: File,
      pageRange: IntRange?,
      ocrRecognizer: OcrRecognizer,
      ocrEnabled: Boolean,
    ): List<DocumentPage> {
      val range = PdfTextExtractor.clampPageRange(pages.size, pageRange)
      return range.map { pageNumber ->
        DocumentPage(pageNumber = pageNumber, text = pages[pageNumber - 1])
      }
    }

    override suspend fun renderAndOcrPage(
      file: File,
      pageNumber: Int,
      ocrRecognizer: OcrRecognizer,
    ): DocumentPage? = pages.getOrNull(pageNumber - 1)?.let { DocumentPage(pageNumber, it) }
  }

  @Test
  fun missingPdf_throwsFileNotFoundExceptionBeforeCallingBackend() {
    val extractor = PdfTextExtractor(noOpOcr, FakePdfBackend(listOf("unused")))
    val missing = File(tempFolder.root, "missing.pdf")

    assertThrows(FileNotFoundException::class.java) {
      extractor.pageCount(missing)
    }
    assertThrows(FileNotFoundException::class.java) {
      runBlocking { extractor.extractPages(missing) }
    }
  }

  @Test
  fun existingPdf_extractsRequestedPageRangesAndReportsCount(): Unit = runBlocking {
    val pdf = tempFolder.newFile("lease.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46)) }
    val extractor = PdfTextExtractor(noOpOcr, FakePdfBackend(listOf("Page 1 lease", "Page 2 terms", "Page 3 sig")))

    assertThat(extractor.pageCount(pdf)).isEqualTo(3)
    val all = extractor.extractPages(pdf)
    assertThat(all.map { it.pageNumber to it.text }).containsExactly(
      1 to "Page 1 lease",
      2 to "Page 2 terms",
      3 to "Page 3 sig",
    ).inOrder()

    val subset = extractor.extractPages(pdf, pageRange = 2..5)
    assertThat(subset.map { it.pageNumber }).containsExactly(2, 3).inOrder()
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
}
