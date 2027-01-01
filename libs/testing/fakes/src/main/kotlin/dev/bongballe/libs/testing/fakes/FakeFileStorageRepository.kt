package dev.bongballe.libs.testing.fakes

import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.TrashedDocument
import java.io.File

open class FakeFileStorageRepository(
  var scannedDocuments: List<DocumentMetadata> = emptyList(),
  var directoryEntries: List<File> = emptyList(),
  var trashedDocuments: MutableList<TrashedDocument> = mutableListOf(),
) : FileStorageRepository {
  val trashedIds = mutableListOf<DocumentId>()
  val restoredIds = mutableListOf<DocumentId>()
  var scanCalls = 0
  var listDirectoryCalls = 0

  override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> {
    scanCalls++
    return scannedDocuments
  }

  override fun resolveFile(id: DocumentId): File = File("/tmp", id.relativePath)

  override suspend fun computeSha256(id: DocumentId): String = "sha:${id.relativePath}"

  override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null

  override suspend fun listDirectory(directory: File): List<File> {
    listDirectoryCalls++
    return directoryEntries
  }

  override suspend fun renameFile(file: File, newName: String): File? = null

  override suspend fun moveFile(file: File, targetDirectory: File): File? = null

  override suspend fun copyFile(file: File, targetDirectory: File): File? = null

  override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument {
    trashedIds.add(id)
    val metadata = scannedDocuments.firstOrNull { it.id == id }
    val entry = TrashedDocument(
      id = id,
      displayName = metadata?.displayName ?: id.relativePath.substringAfterLast('/'),
      originalPath = id.relativePath,
      sizeBytes = metadata?.sizeBytes ?: 0L,
      trashedAtEpochMillis = nowEpochMillis,
    )
    trashedDocuments.add(entry)
    return entry
  }

  override suspend fun restoreDocument(id: DocumentId): Boolean {
    restoredIds.add(id)
    return trashedDocuments.removeAll { it.id == id }
  }

  override suspend fun listTrashedDocuments(): List<TrashedDocument> = trashedDocuments.toList()

  override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int = 0
}
