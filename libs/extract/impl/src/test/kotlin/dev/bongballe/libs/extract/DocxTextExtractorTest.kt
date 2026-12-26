package dev.bongballe.libs.extract

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocxTextExtractorTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val extractor = DocxTextExtractor()

  @Test
  fun validDocx_extractsParagraphsTabsAndLineBreaks() {
    val xml = """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:body>
          <w:p>
            <w:pPr><w:tabs><w:tab w:val="left" w:pos="720"/></w:tabs></w:pPr>
            <w:r><w:t>Invoice</w:t><w:tab/><w:t>$420.00</w:t></w:r>
          </w:p>
          <w:p>
            <w:r><w:t>Line one</w:t><w:br/><w:t>Line two</w:t></w:r>
          </w:p>
        </w:body>
      </w:document>
    """.trimIndent()
    val docx = writeDocx("invoice.docx", xml)

    val pages = extractor.extractPages(docx)
    assertThat(pages).hasSize(1)
    assertThat(pages[0].text).isEqualTo("Invoice\t$420.00\nLine one\nLine two")
  }

  @Test
  fun alternateContentAndNestedParagraphs_avoidDuplicateFallbackAndPreserveOuterText() {
    val xml = """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      <w:document
        xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006">
        <w:body>
          <w:p>
            <w:r><w:t>Outer before </w:t></w:r>
            <mc:AlternateContent>
              <mc:Choice Requires="wps">
                <w:p><w:r><w:t>TextBox content</w:t></w:r></w:p>
              </mc:Choice>
              <mc:Fallback>
                <w:p><w:r><w:t>Duplicate fallback content</w:t></w:r></w:p>
              </mc:Fallback>
            </mc:AlternateContent>
            <w:r><w:t>Outer after</w:t></w:r>
          </w:p>
        </w:body>
      </w:document>
    """.trimIndent()
    val docx = writeDocx("nested.docx", xml)

    val text = extractor.extractPages(docx).single().text
    assertThat(text).contains("TextBox content")
    assertThat(text).contains("Outer before Outer after")
    assertThat(text).doesNotContain("Duplicate fallback content")
  }

  @Test
  fun oversizedXmlEntry_throwsIOExceptionBeforeOom() {
    val xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
      "<w:body><w:p><w:r><w:t>${"x".repeat(4_096)}</w:t></w:r></w:p></w:body></w:document>"
    val docx = writeDocx("bomb.docx", xml)
    val capped = DocxTextExtractor(maxXmlBytes = 1_024L)

    assertThrows(IOException::class.java) {
      capped.extractPages(docx)
    }
  }

  @Test
  fun malformedXmlAndNonZip_throwIOException() {
    val malformed = writeDocx("broken.docx", "<w:document><w:body><w:p>")
    assertThrows(IOException::class.java) {
      extractor.extractPages(malformed)
    }

    val notAZip = tempFolder.newFile("plain.docx").apply { writeText("not a zip") }
    assertThrows(IOException::class.java) {
      extractor.extractPages(notAZip)
    }
  }

  private fun writeDocx(name: String, documentXml: String): File {
    val file = tempFolder.newFile(name)
    ZipOutputStream(FileOutputStream(file)).use { zip ->
      zip.putNextEntry(ZipEntry("word/document.xml"))
      zip.write(documentXml.toByteArray(Charsets.UTF_8))
      zip.closeEntry()
    }
    return file
  }
}
