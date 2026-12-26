package dev.bongballe.libs.extract

import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Dependency-free DOCX text extractor that streams `word/document.xml` from the zip container.
 * A non-zip file or a zip missing `word/document.xml` throws [IOException] rather than returning
 * an empty document.
 */
@Inject
internal class DocxTextExtractor {

  fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    if (pageRange != null && 1 !in pageRange) {
      return emptyList()
    }
    val text = extractText(file)
    return listOf(DocumentPage(pageNumber = 1, text = text))
  }

  private fun extractText(file: File): String {
    ZipInputStream(file.inputStream().buffered()).use { zip ->
      var sawAnyEntry = false
      while (true) {
        val entry = zip.nextEntry ?: break
        sawAnyEntry = true
        if (entry.name == WORD_DOCUMENT_XML) {
          return parseDocumentXml(zip)
        }
        zip.closeEntry()
      }
      if (!sawAnyEntry) {
        throw IOException("Not a valid DOCX zip archive: ${file.name}")
      }
      throw IOException("DOCX archive missing $WORD_DOCUMENT_XML: ${file.name}")
    }
  }

  private fun parseDocumentXml(input: InputStream): String {
    val factory = SAXParserFactory.newInstance().apply {
      isNamespaceAware = true
      setFeatureSafely("http://apache.org/xml/features/disallow-doctype-decl", true)
      setFeatureSafely("http://xml.org/sax/features/external-general-entities", false)
      setFeatureSafely("http://xml.org/sax/features/external-parameter-entities", false)
    }
    val handler = WordDocumentHandler()
    // Wrap so SAX does not close the underlying ZipInputStream.
    val nonClosingInput = object : InputStream() {
      override fun read(): Int = input.read()
      override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len)
    }
    factory.newSAXParser().parse(nonClosingInput, handler)
    return handler.buildText()
  }

  private fun SAXParserFactory.setFeatureSafely(name: String, value: Boolean) {
    try {
      setFeature(name, value)
    } catch (_: Exception) {
      // Optional parser hardening feature not supported by this XML parser implementation.
    }
  }

  private class WordDocumentHandler : DefaultHandler() {
    private val paragraphs = mutableListOf<String>()
    private val currentParagraph = StringBuilder()
    private var inTextElement = false
    private var tabsDepth = 0

    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes?) {
      when (elementName(localName, qName)) {
        "t" -> inTextElement = true
        "tabs" -> tabsDepth++
        "tab" -> if (tabsDepth == 0) currentParagraph.append('\t')
        "br", "cr" -> currentParagraph.append('\n')
      }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
      if (inTextElement) {
        currentParagraph.append(ch, start, length)
      }
    }

    override fun endElement(uri: String?, localName: String, qName: String) {
      when (elementName(localName, qName)) {
        "t" -> inTextElement = false
        "tabs" -> if (tabsDepth > 0) tabsDepth--
        "p" -> {
          paragraphs.add(currentParagraph.toString())
          currentParagraph.setLength(0)
        }
      }
    }

    fun buildText(): String {
      if (currentParagraph.isNotEmpty()) {
        paragraphs.add(currentParagraph.toString())
        currentParagraph.setLength(0)
      }
      return paragraphs.joinToString("\n").trimEnd('\n')
    }

    private fun elementName(localName: String, qName: String): String =
      localName.ifEmpty { qName.substringAfter(':') }
  }

  private companion object {
    const val WORD_DOCUMENT_XML = "word/document.xml"
  }
}
