package dev.bongballe.libs.extract

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentType
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentExtractorTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val extractor = DefaultDocumentExtractor(
    pdfExtractor = PdfTextExtractor(NoOpOcrRecognizer),
    docxExtractor = DocxTextExtractor(),
    plainTextExtractor = PlainTextExtractor(),
    imageExtractor = ImageTextExtractor(NoOpOcrRecognizer),
    ioContext = Dispatchers.Unconfined,
  )

  @Test
  fun plainTextAndMarkdown_extractUtf8Content() = runBlocking {
    val txt = tempFolder.newFile("notes.txt").apply {
      writeText("Renters insurance renews Nov 15, 2026 📄", Charsets.UTF_8)
    }
    val md = tempFolder.newFile("readme.md").apply {
      writeText("# Notes\n- Electric bill due Oct 3", Charsets.UTF_8)
    }

    val txtPages = extractor.extractPages(txt, DocumentType.TEXT)
    assertThat(txtPages).hasSize(1)
    assertThat(txtPages[0].pageNumber).isEqualTo(1)
    assertThat(txtPages[0].text).isEqualTo("Renters insurance renews Nov 15, 2026 📄")
    assertThat(extractor.pageCount(txt, DocumentType.TEXT)).isEqualTo(1)

    val mdPages = extractor.extractPages(md, DocumentType.MARKDOWN)
    assertThat(mdPages).hasSize(1)
    assertThat(mdPages[0].text).contains("Electric bill due Oct 3")
    assertThat(extractor.extractPages(md, DocumentType.MARKDOWN, pageRange = 2..3)).isEmpty()
  }

  @Test
  fun missingPlainTextFile_throwsFileNotFoundException() {
    val missing = File(tempFolder.root, "missing.txt")

    assertThrows(FileNotFoundException::class.java) {
      runBlocking { extractor.extractPages(missing, DocumentType.TEXT) }
    }
  }

  @Test
  fun unsupportedDocumentType_throwsUnsupportedOperationException() {
    val bin = tempFolder.newFile("archive.bin")

    assertThrows(UnsupportedOperationException::class.java) {
      runBlocking { extractor.extractPages(bin, DocumentType.OTHER) }
    }
    assertThrows(UnsupportedOperationException::class.java) {
      runBlocking { extractor.pageCount(bin, DocumentType.OTHER) }
    }
  }

  @Test
  fun pdfClampPageRange_handlesBatchingAndEdgeCases() {
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 0, requested = null)).isEmpty()
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = null)).isEqualTo(1..10)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 600, requested = 1..25)).isEqualTo(1..25)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 600, requested = 576..625)).isEqualTo(576..600)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = -3..4)).isEqualTo(1..4)
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = 11..20)).isEmpty()
    assertThat(PdfTextExtractor.clampPageRange(totalPages = 10, requested = IntRange.EMPTY)).isEmpty()
  }
}
