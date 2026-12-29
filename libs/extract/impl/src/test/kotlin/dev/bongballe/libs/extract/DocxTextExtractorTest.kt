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

  @Test
  fun headersAndFooters_areExtractedInOrderAndShareCumulativeByteCap() {
    val headerXml = """
      <?xml version="1.0" encoding="UTF-8"?>
      <w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:p><w:r><w:t>Header Title</w:t></w:r></w:p>
      </w:hdr>
    """.trimIndent()
    val docXml = """
      <?xml version="1.0" encoding="UTF-8"?>
      <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:body><w:p><w:r><w:t>Body Text</w:t></w:r></w:p></w:body>
      </w:document>
    """.trimIndent()
    val footerXml = """
      <?xml version="1.0" encoding="UTF-8"?>
      <w:ftr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:p><w:r><w:t>Footer Confidential</w:t></w:r></w:p>
      </w:ftr>
    """.trimIndent()

    val docx = writeZipEntries(
      "with_hf.docx",
      linkedMapOf(
        "word/footer1.xml" to footerXml,
        "word/document.xml" to docXml,
        "word/header1.xml" to headerXml,
      ),
    )

    val text = extractor.extractPages(docx).single().text
    assertThat(text).isEqualTo("Header Title\nBody Text\nFooter Confidential")

    val headerPad = "<w:hdr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
      "<w:p><w:r><w:t>${"h".repeat(600)}</w:t></w:r></w:p></w:hdr>"
    val bodyPad = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
      "<w:body><w:p><w:r><w:t>${"b".repeat(600)}</w:t></w:r></w:p></w:body></w:document>"
    val combinedBomb = writeZipEntries(
      "combined_bomb.docx",
      linkedMapOf("word/header1.xml" to headerPad, "word/document.xml" to bodyPad),
    )
    assertThrows(IOException::class.java) {
      DocxTextExtractor(maxXmlBytes = 1_024L).extractPages(combinedBomb)
    }
  }

  private fun writeDocx(name: String, documentXml: String): File =
    writeZipEntries(name, mapOf("word/document.xml" to documentXml))

  private fun writeZipEntries(name: String, entries: Map<String, String>): File {
    val file = tempFolder.newFile(name)
    ZipOutputStream(FileOutputStream(file)).use { zip ->
      for ((entryName, content) in entries) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    return file
  }
}
