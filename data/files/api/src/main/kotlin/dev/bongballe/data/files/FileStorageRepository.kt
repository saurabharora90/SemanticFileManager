package dev.bongballe.data.files

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.ScanRoot
import dev.bongballe.libs.model.TrashedDocument
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

interface FileStorageRepository {
  /** Fast stat-only scan of supported documents and images under [roots]. */
  suspend fun scanDocuments(roots: Set<ScanRoot> = ScanRoot.entries.toSet()): List<DocumentMetadata>

  /** Resolves a [DocumentId] to its [File] on disk, rejecting path traversal attempts. */
  fun resolveFile(id: DocumentId): File

  suspend fun computeSha256(id: DocumentId): String

  suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint?

  suspend fun listDirectory(directory: File): List<File>

  suspend fun renameFile(file: File, newName: String): File?

  suspend fun moveFile(file: File, targetDirectory: File): File?

  suspend fun copyFile(file: File, targetDirectory: File): File?

  suspend fun trashDocument(
    id: DocumentId,
    nowEpochMillis: Long = System.currentTimeMillis(),
  ): TrashedDocument

  suspend fun restoreDocument(id: DocumentId): Boolean

  suspend fun listTrashedDocuments(): List<TrashedDocument>

  suspend fun purgeExpiredTrash(
    nowEpochMillis: Long = System.currentTimeMillis(),
    retentionMillis: Long = DEFAULT_TRASH_RETENTION_MILLIS,
  ): Int

  companion object {
    val DEFAULT_TRASH_RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(30)
  }
}

object DocumentTypeResolver {
  private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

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
