package dev.bongballe.libs.extract

import dev.bongballe.libs.model.DocumentPage
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import logcat.LogPriority
import logcat.asLog
import logcat.logcat
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/**
 * Dependency-free DOCX text extractor that streams `word/document.xml`, `word/header*.xml`, and
 * `word/footer*.xml` from the zip container with a shared cumulative decompressed byte cap
 * (zip-bomb protection). Handles `<mc:AlternateContent>` by skipping `<mc:Fallback>` duplicates
 * and uses a stack for nested `<w:p>` elements.
 */
internal class DocxTextExtractor(private val maxXmlBytes: Long = DEFAULT_MAX_XML_BYTES) {

  fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    if (pageRange != null && 1 !in pageRange) {
      return emptyList()
    }
    val text = extractText(file)
    logcat(LogPriority.DEBUG) { "DOCX extract complete: ${file.name}, chars=${text.length}" }
    return listOf(DocumentPage(pageNumber = 1, text = text))
  }

  private fun extractText(file: File): String {
    val bytesRead = AtomicLong(0L)
    val headers = TreeMap<String, String>()
    var body: String? = null
    val footers = TreeMap<String, String>()

    ZipInputStream(file.inputStream().buffered()).use { zip ->
      var sawAnyEntry = false
      while (true) {
        val entry = zip.nextEntry ?: break
        sawAnyEntry = true
        when {
          entry.name == WORD_DOCUMENT_XML -> {
            body = parseDocumentXml(zip, file.name, entry.name, bytesRead)
          }
          entry.name.startsWith(WORD_HEADER_PREFIX) && entry.name.endsWith(XML_SUFFIX) -> {
            headers[entry.name] = parseDocumentXml(zip, file.name, entry.name, bytesRead)
          }
          entry.name.startsWith(WORD_FOOTER_PREFIX) && entry.name.endsWith(XML_SUFFIX) -> {
            footers[entry.name] = parseDocumentXml(zip, file.name, entry.name, bytesRead)
          }
        }
        zip.closeEntry()
      }
      if (!sawAnyEntry) {
        logcat(LogPriority.WARN) { "Not a valid DOCX zip archive: ${file.name}" }
        throw IOException("Not a valid DOCX zip archive: ${file.name}")
      }
      val resolvedBody = body ?: run {
        logcat(LogPriority.WARN) { "DOCX archive missing $WORD_DOCUMENT_XML: ${file.name}" }
        throw IOException("DOCX archive missing $WORD_DOCUMENT_XML: ${file.name}")
      }
      return buildList {
        headers.values.filter { it.isNotBlank() }.forEach(::add)
        if (resolvedBody.isNotBlank()) add(resolvedBody)
        footers.values.filter { it.isNotBlank() }.forEach(::add)
      }.joinToString("\n")
    }
  }

  private fun parseDocumentXml(
    input: InputStream,
    fileName: String,
    entryName: String,
    cumulativeBytes: AtomicLong,
  ): String {
    val factory = SAXParserFactory.newInstance().apply {
      isNamespaceAware = true
      setFeatureSafely("http://apache.org/xml/features/disallow-doctype-decl", true)
      setFeatureSafely("http://xml.org/sax/features/external-general-entities", false)
      setFeatureSafely("http://xml.org/sax/features/external-parameter-entities", false)
    }
    val handler = WordDocumentHandler()
    val boundedNonClosingInput = BoundedNonClosingInputStream(input, maxXmlBytes, fileName, cumulativeBytes)
    try {
      factory.newSAXParser().parse(boundedNonClosingInput, handler)
    } catch (e: SAXException) {
      logcat(LogPriority.WARN) { "Malformed DOCX XML in $fileName ($entryName): ${e.asLog()}" }
      throw IOException("Malformed DOCX XML in $entryName", e)
    }
    return handler.buildText()
  }

  private fun SAXParserFactory.setFeatureSafely(name: String, value: Boolean) {
    try {
      setFeature(name, value)
    } catch (_: Exception) {
      // Optional parser hardening feature not supported by this XML parser implementation.
    }
  }

  private class BoundedNonClosingInputStream(
    private val delegate: InputStream,
    private val maxBytes: Long,
    private val fileName: String,
    private val cumulativeBytes: AtomicLong,
  ) : InputStream() {

    override fun read(): Int {
      val value = delegate.read()
      if (value != -1 && cumulativeBytes.incrementAndGet() > maxBytes) {
        logcat(LogPriority.WARN) { "DOCX XML exceeded $maxBytes bytes cap: $fileName" }
        throw IOException("DOCX XML exceeded maximum allowed size ($maxBytes bytes).")
      }
      return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      val count = delegate.read(b, off, len)
      if (count > 0 && cumulativeBytes.addAndGet(count.toLong()) > maxBytes) {
        logcat(LogPriority.WARN) { "DOCX XML exceeded $maxBytes bytes cap: $fileName" }
        throw IOException("DOCX XML exceeded maximum allowed size ($maxBytes bytes).")
      }
      return count
    }
  }

  private class WordDocumentHandler : DefaultHandler() {
    private val paragraphs = mutableListOf<String>()
    private val paragraphStack = ArrayDeque<StringBuilder>()
    private var inTextElement = false
    private var tabsDepth = 0
    private var fallbackDepth = 0

    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes?) {
      val name = elementName(localName, qName)
      if (name == "Fallback") {
        fallbackDepth++
        return
      }
      if (fallbackDepth > 0) return

      when (name) {
        "p" -> paragraphStack.addLast(StringBuilder())
        "t" -> inTextElement = true
        "tabs" -> tabsDepth++
        "tab" -> if (tabsDepth == 0) currentParagraph().append('\t')
        "br", "cr" -> currentParagraph().append('\n')
      }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
      if (fallbackDepth == 0 && inTextElement) {
        currentParagraph().append(ch, start, length)
      }
    }

    override fun endElement(uri: String?, localName: String, qName: String) {
      val name = elementName(localName, qName)
      if (name == "Fallback") {
        if (fallbackDepth > 0) fallbackDepth--
        return
      }
      if (fallbackDepth > 0) return

      when (name) {
        "t" -> inTextElement = false
        "tabs" -> if (tabsDepth > 0) tabsDepth--
        "p" -> {
          if (paragraphStack.isNotEmpty()) {
            paragraphs.add(paragraphStack.removeLast().toString())
          }
        }
      }
    }

    fun buildText(): String {
      while (paragraphStack.isNotEmpty()) {
        val remaining = paragraphStack.removeLast().toString()
        if (remaining.isNotEmpty()) {
          paragraphs.add(remaining)
        }
      }
      return paragraphs.joinToString("\n").trimEnd('\n')
    }

    private fun currentParagraph(): StringBuilder =
      paragraphStack.lastOrNull() ?: StringBuilder().also { paragraphStack.addLast(it) }

    private fun elementName(localName: String, qName: String): String =
      localName.ifEmpty { qName.substringAfter(':') }
  }

  internal companion object {
    const val DEFAULT_MAX_XML_BYTES = 8L * 1024L * 1024L
    const val WORD_DOCUMENT_XML = "word/document.xml"
    const val WORD_HEADER_PREFIX = "word/header"
    const val WORD_FOOTER_PREFIX = "word/footer"
    const val XML_SUFFIX = ".xml"
  }
}
