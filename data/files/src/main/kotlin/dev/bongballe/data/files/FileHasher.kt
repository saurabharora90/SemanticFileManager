package dev.bongballe.data.files

import dev.bongballe.libs.model.DocumentType
import dev.zacsweers.metro.Inject
import java.io.File
import java.security.MessageDigest
import java.util.Locale

@Inject
internal class FileHasher {
  fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER_SIZE)
    file.inputStream().buffered().use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString(separator = "") { byte ->
      String.format(Locale.US, "%02x", byte)
    }
  }

  private companion object {
    const val BUFFER_SIZE = 8 * 1024
  }
}

internal object DocumentTypeResolver {
  private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "heic", "heif")

  fun resolve(fileName: String): DocumentType {
    val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)
    return when (ext) {
      "pdf" -> DocumentType.PDF
      "docx" -> DocumentType.DOCX
      "txt" -> DocumentType.TEXT
      "md", "markdown" -> DocumentType.MARKDOWN
      in IMAGE_EXTENSIONS -> DocumentType.IMAGE
      else -> DocumentType.OTHER
    }
  }
}
