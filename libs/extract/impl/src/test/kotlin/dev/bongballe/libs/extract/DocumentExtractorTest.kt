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

  private val extractor = DefaultDocumentExtractor(ioContext = Dispatchers.Unconfined)

  @Test
  fun plainTextAndMarkdown_extractUtf8Content(): Unit = runBlocking {
    val txt = tempFolder.newFile("notes.txt").apply {
      writeText("Renters insurance renews Nov 15, 2026 \uD83D\uDCC4", Charsets.UTF_8)
    }
    val md = tempFolder.newFile("readme.md").apply {
      writeText("# Notes\n- Electric bill due Oct 3", Charsets.UTF_8)
    }

    val txtPages = extractor.extractPages(txt, DocumentType.TEXT)
    assertThat(txtPages).hasSize(1)
    assertThat(txtPages[0].pageNumber).isEqualTo(1)
    assertThat(txtPages[0].text).isEqualTo("Renters insurance renews Nov 15, 2026 \uD83D\uDCC4")
    assertThat(extractor.pageCount(txt, DocumentType.TEXT)).isEqualTo(1)

    val mdPages = extractor.extractPages(md, DocumentType.MARKDOWN)
    assertThat(mdPages).hasSize(1)
    assertThat(mdPages[0].text).contains("Electric bill due Oct 3")
    assertThat(extractor.extractPages(md, DocumentType.MARKDOWN, pageRange = 2..3)).isEmpty()
  }

  @Test
  fun plainTextExtractor_enforcesMaxCharsCapWithoutSplittingSurrogates() {
    val huge = tempFolder.newFile("huge.log").apply {
      writeText("a".repeat(99) + "\uD83D\uDCC4" + "b".repeat(50), Charsets.UTF_8)
    }
    val bounded = PlainTextExtractor(maxChars = 100)
    val pages = bounded.extractPages(huge)

    assertThat(pages).hasSize(1)
    assertThat(pages[0].text.length).isEqualTo(99)
    assertThat(Character.isHighSurrogate(pages[0].text.last())).isFalse()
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
}
