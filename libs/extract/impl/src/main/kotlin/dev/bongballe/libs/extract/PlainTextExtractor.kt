package dev.bongballe.libs.extract

import dev.bongballe.libs.model.DocumentPage
import java.io.File
import java.io.FileNotFoundException
import logcat.LogPriority
import logcat.logcat

/**
 * Streams plain text / Markdown files with a hard character cap so oversized logs or dumps in
 * `Download/` cannot OOM the indexer.
 */
internal class PlainTextExtractor(private val maxChars: Int = DEFAULT_MAX_CHARS) {
  fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    if (pageRange != null && 1 !in pageRange) {
      return emptyList()
    }
    val text = readBoundedUtf8(file, maxChars)
    return listOf(DocumentPage(pageNumber = 1, text = text))
  }

  private fun readBoundedUtf8(file: File, limit: Int): String {
    val result = StringBuilder()
    val buffer = CharArray(BUFFER_SIZE)
    var truncated = false
    file.bufferedReader(Charsets.UTF_8).use { reader ->
      var remaining = limit
      while (remaining > 0) {
        val read = reader.read(buffer, 0, minOf(buffer.size, remaining))
        if (read <= 0) break
        result.append(buffer, 0, read)
        remaining -= read
      }
      if (remaining == 0 && reader.read() != -1) {
        truncated = true
      }
    }
    if (truncated) {
      logcat(LogPriority.DEBUG) { "Plain text truncated at maxChars=$limit: ${file.name}" }
    }
    if (result.isNotEmpty() && Character.isHighSurrogate(result[result.length - 1])) {
      result.setLength(result.length - 1)
    }
    return result.toString()
  }

  internal companion object {
    const val DEFAULT_MAX_CHARS = 500_000
    private const val BUFFER_SIZE = 8_192
  }
}
