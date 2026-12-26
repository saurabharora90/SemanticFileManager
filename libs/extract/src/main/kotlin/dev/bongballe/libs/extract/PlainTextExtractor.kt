package dev.bongballe.libs.extract

import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException

@Inject
internal class PlainTextExtractor {
  fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    if (pageRange != null && 1 !in pageRange) {
      return emptyList()
    }
    return listOf(DocumentPage(pageNumber = 1, text = file.readText(Charsets.UTF_8)))
  }
}
