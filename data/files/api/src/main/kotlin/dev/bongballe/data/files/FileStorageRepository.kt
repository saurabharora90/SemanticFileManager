package dev.bongballe.data.files

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.TrashedDocument
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

interface FileStorageRepository {
  /** Fast stat-only scan of all readable non-hidden files across primary external storage. */
  suspend fun scanDocuments(
    excludedRelativeDirs: Set<String> = DEFAULT_EXCLUDED_RELATIVE_DIRS,
  ): List<DocumentMetadata>

  /** Returns the shared in-memory storage snapshot, scanning only when empty, invalidated, or forced. */
  suspend fun getScannedDocuments(forceRefresh: Boolean = false): List<DocumentMetadata> = scanDocuments()

  /** Monotonically increasing version of the latest completed default-exclusion snapshot scan. */
  val scannedDocumentsVersion: Long
    get() = 0L

  /** True when the shared default-exclusion snapshot is populated and has not been invalidated. */
  val hasFreshScanSnapshot: Boolean
    get() = false

  /**
   * Resolves a [DocumentId] to its [File] on disk, enforcing lexical path containment against the
   * canonical storage root (avoiding per-file symlink resolution). Mutating operations
   * (`trashDocument`, `restoreDocument`, `moveFile`, `copyFile`) verify canonical symlink containment.
   */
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

  suspend fun emptyTrash(): Int = purgeExpiredTrash(retentionMillis = 0L)

  suspend fun purgeExpiredTrash(
    nowEpochMillis: Long = System.currentTimeMillis(),
    retentionMillis: Long = DEFAULT_TRASH_RETENTION_MILLIS,
  ): Int

  companion object {
    val DEFAULT_EXCLUDED_RELATIVE_DIRS: Set<String> = setOf("Android/data", "Android/obb")
    val DEFAULT_TRASH_RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(30)
  }
}

object DocumentTypeResolver {
  private val TEXT_EXTENSIONS = setOf(
    "txt",
    "csv",
    "json",
    "xml",
    "html",
    "htm",
    "log",
    "yaml",
    "yml",
    "ini",
    "properties",
  )
  private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "bmp")

  fun resolve(fileName: String): DocumentType {
    val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
    return when (ext) {
      "pdf" -> DocumentType.PDF
      "docx" -> DocumentType.DOCX
      "md", "markdown" -> DocumentType.MARKDOWN
      in TEXT_EXTENSIONS -> DocumentType.TEXT
      in IMAGE_EXTENSIONS -> DocumentType.IMAGE
      else -> DocumentType.OTHER
    }
  }
}
