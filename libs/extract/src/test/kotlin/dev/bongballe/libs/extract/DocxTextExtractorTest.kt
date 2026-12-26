package dev.bongballe.libs.extract

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.FileNotFoundException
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
  fun extractsParagraphsTabsLineBreaksAndSkipsTabStopDefinitions() {
    val xml =
      """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:body>
          <w:p>
            <w:pPr>
              <w:tabs>
                <w:tab w:val="left" w:pos="720"/>
              </w:tabs>
            </w:pPr>
            <w:r><w:t>Lease Agreement</w:t></w:r>
          </w:p>
          <w:p>
            <w:r><w:t>Rent</w:t></w:r>
            <w:r><w:tab/></w:r>
            <w:r><w:t>$2,400</w:t></w:r>
            <w:r><w:br/></w:r>
            <w:r><w:t>Due 1st of month</w:t></w:r>
          </w:p>
          <w:p>
            <w:r><w:t>Ends</w:t><w:cr/><w:t>Dec 31, 2026</w:t></w:r>
          </w:p>
        </w:body>
      </w:document>
      """.trimIndent()

    val docx = writeZip("lease.docx", mapOf("word/document.xml" to xml))
    val pages = extractor.extractPages(docx)

    assertThat(pages).hasSize(1)
    assertThat(pages[0].pageNumber).isEqualTo(1)
    assertThat(pages[0].text).isEqualTo(
      "Lease Agreement\nRent\t$2,400\nDue 1st of month\nEnds\nDec 31, 2026",
    )
  }

  @Test
  fun pageRangeExcludingPageOne_returnsEmptyList() {
    val xml =
      """
      <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:body><w:p><w:r><w:t>Hello</w:t></w:r></w:p></w:body>
      </w:document>
      """.trimIndent()
    val docx = writeZip("hello.docx", mapOf("word/document.xml" to xml))

    assertThat(extractor.extractPages(docx, pageRange = 2..5)).isEmpty()
  }

  @Test
  fun nonZipFile_throwsIoException() {
    val badFile = tempFolder.newFile("not-a-zip.docx").apply {
      writeText("plain text pretending to be docx")
    }

    assertThrows(IOException::class.java) { extractor.extractPages(badFile) }
  }

  @Test
  fun zipMissingDocumentXml_throwsIoException() {
    val incompleteZip = writeZip("missing.docx", mapOf("word/styles.xml" to "<styles/>"))

    assertThrows(IOException::class.java) { extractor.extractPages(incompleteZip) }
  }

  @Test
  fun missingFile_throwsFileNotFoundException() {
    val missing = File(tempFolder.root, "does-not-exist.docx")

    assertThrows(FileNotFoundException::class.java) { extractor.extractPages(missing) }
  }

  private fun writeZip(name: String, entries: Map<String, String>): File {
    val file = tempFolder.newFile(name)
    ZipOutputStream(file.outputStream()).use { zos ->
      for ((entryName, content) in entries) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
      }
    }
    return file
  }
}
