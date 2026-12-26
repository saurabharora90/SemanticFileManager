package dev.bongballe.data.files

import androidx.annotation.VisibleForTesting
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.ScanRoot
import dev.bongballe.libs.model.TrashedDocument
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Properties
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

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

    @VisibleForTesting
    fun create(
      rootProvider: StorageRootProvider,
      imageFingerprinter: ImageFingerprinter,
      ioContext: CoroutineContext,
    ): FileStorageRepository =
      DefaultFileStorageRepository(
        rootProvider = rootProvider,
        fileHasher = FileHasher(),
        imageFingerprinter = imageFingerprinter,
        ioContext = ioContext,
      )
  }
}

@ContributesBinding(AppScope::class)
@Inject
internal class DefaultFileStorageRepository(
  private val rootProvider: StorageRootProvider,
  private val fileHasher: FileHasher,
  private val imageFingerprinter: ImageFingerprinter,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : FileStorageRepository {

  override suspend fun scanDocuments(roots: Set<ScanRoot>): List<DocumentMetadata> =
    withContext(ioContext) {
      val storageRoot = rootProvider.externalStorageRoot.canonicalFile
      val results = mutableListOf<DocumentMetadata>()

      for (root in roots) {
        val dir = File(storageRoot, root.relativeDir)
        if (!dir.isDirectory) continue

        dir.walkTopDown()
          .filter { it.isFile && !it.name.startsWith(".") }
          .forEach { file ->
            val type = DocumentTypeResolver.resolve(file.name)
            if (type == DocumentType.OTHER) return@forEach

            val canonical = file.canonicalFile
            val relative = canonical.toRelativeString(storageRoot).replace(File.separatorChar, '/')
            if (relative.startsWith("..") || relative.startsWith("/")) return@forEach

            results.add(
              DocumentMetadata(
                id = DocumentId(relative),
                displayName = file.name,
                type = type,
                scanRoot = root,
                sizeBytes = file.length().coerceAtLeast(0L),
                lastModifiedEpochMillis = file.lastModified(),
              ),
            )
          }
      }
      results.sortedByDescending { it.lastModifiedEpochMillis }
    }

  override fun resolveFile(id: DocumentId): File {
    val storageRoot = rootProvider.externalStorageRoot.canonicalFile
    val resolved = File(storageRoot, id.relativePath).canonicalFile
    val rootPath = storageRoot.path
    require(resolved.path == rootPath || resolved.path.startsWith("$rootPath${File.separator}")) {
      "Path escapes storage root: ${id.relativePath}"
    }
    return resolved
  }

  override suspend fun computeSha256(id: DocumentId): String =
    withContext(ioContext) {
      val file = resolveFile(id)
      if (!file.isFile) throw FileNotFoundException("File not found: ${file.path}")
      fileHasher.sha256(file)
    }

  override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? =
    withContext(ioContext) {
      val file = resolveFile(id)
      if (!file.isFile) return@withContext null
      imageFingerprinter.fingerprint(file)
    }

  override suspend fun listDirectory(directory: File): List<File> =
    withContext(ioContext) {
      if (!directory.isDirectory) return@withContext emptyList()
      directory.listFiles()
        ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        .orEmpty()
    }

  override suspend fun renameFile(file: File, newName: String): File? =
    withContext(ioContext) {
      require(newName.isNotBlank() && !newName.contains(File.separatorChar) && !newName.contains('/')) {
        "Invalid filename: $newName"
      }
      if (!file.exists()) return@withContext null
      val target = File(file.parentFile, newName)
      if (target.exists()) return@withContext null
      if (file.renameTo(target)) target else null
    }

  override suspend fun moveFile(file: File, targetDirectory: File): File? =
    withContext(ioContext) {
      if (!file.exists()) return@withContext null
      if (!targetDirectory.exists() && !targetDirectory.mkdirs()) return@withContext null
      val target = uniqueTargetFile(targetDirectory, file.name)
      if (moveOrCopyAndDelete(file, target)) target else null
    }

  override suspend fun copyFile(file: File, targetDirectory: File): File? =
    withContext(ioContext) {
      if (!file.isFile) return@withContext null
      if (!targetDirectory.exists() && !targetDirectory.mkdirs()) return@withContext null
      val target = uniqueTargetFile(targetDirectory, file.name)
      file.copyTo(target, overwrite = false)
      target
    }

  override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument =
    withContext(ioContext) {
      val source = resolveFile(id)
      if (!source.isFile) throw FileNotFoundException("File not found: ${source.path}")

      val trashDir = rootProvider.trashDirectory
      if (!trashDir.exists() && !trashDir.mkdirs()) {
        throw IOException("Unable to create trash directory: ${trashDir.path}")
      }

      val token = UUID.randomUUID().toString()
      val trashedPayload = File(trashDir, "$token$PAYLOAD_SUFFIX")
      val sizeBytes = source.length().coerceAtLeast(0L)
      if (!moveOrCopyAndDelete(source, trashedPayload)) {
        throw IOException("Failed to move ${source.path} to trash.")
      }

      val trashed = TrashedDocument(
        id = id,
        displayName = source.name,
        originalPath = id.relativePath,
        trashedAtEpochMillis = nowEpochMillis,
        sizeBytes = sizeBytes,
      )
      writeTrashMeta(File(trashDir, "$token$META_SUFFIX"), trashed)
      trashed
    }

  override suspend fun restoreDocument(id: DocumentId): Boolean =
    withContext(ioContext) {
      val entry = findTrashEntry(id) ?: return@withContext false
      val destination = resolveFile(id)
      val parent = destination.parentFile
      if (parent != null && !parent.exists() && !parent.mkdirs()) {
        return@withContext false
      }
      val actualTarget = if (destination.exists()) {
        uniqueTargetFile(requireNotNull(parent), destination.name)
      } else {
        destination
      }
      val moved = moveOrCopyAndDelete(entry.payloadFile, actualTarget)
      if (moved) {
        entry.metaFile.delete()
      }
      moved
    }

  override suspend fun listTrashedDocuments(): List<TrashedDocument> =
    withContext(ioContext) {
      loadTrashEntries()
        .map { it.document }
        .sortedByDescending { it.trashedAtEpochMillis }
    }

  override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int =
    withContext(ioContext) {
      var purged = 0
      for (entry in loadTrashEntries()) {
        if (nowEpochMillis - entry.document.trashedAtEpochMillis >= retentionMillis) {
          entry.payloadFile.delete()
          entry.metaFile.delete()
          purged++
        }
      }
      purged
    }

  private fun moveOrCopyAndDelete(source: File, target: File): Boolean {
    if (source.renameTo(target)) return true
    return try {
      source.copyTo(target, overwrite = false)
      source.delete()
    } catch (_: IOException) {
      target.delete()
      false
    }
  }

  private fun uniqueTargetFile(directory: File, fileName: String): File {
    val direct = File(directory, fileName)
    if (!direct.exists()) return direct
    val base = fileName.substringBeforeLast('.', fileName)
    val ext = fileName.substringAfterLast('.', "")
    var index = 1
    while (true) {
      val candidateName = if (ext.isEmpty()) "$base ($index)" else "$base ($index).$ext"
      val candidate = File(directory, candidateName)
      if (!candidate.exists()) return candidate
      index++
    }
  }

  private data class TrashEntry(val document: TrashedDocument, val payloadFile: File, val metaFile: File)

  private fun findTrashEntry(id: DocumentId): TrashEntry? =
    loadTrashEntries().firstOrNull { it.document.id == id }

  private fun loadTrashEntries(): List<TrashEntry> {
    val trashDir = rootProvider.trashDirectory
    if (!trashDir.isDirectory) return emptyList()
    return trashDir.listFiles()
      .orEmpty()
      .filter { it.isFile && it.name.endsWith(META_SUFFIX) }
      .mapNotNull { metaFile ->
        val token = metaFile.name.removeSuffix(META_SUFFIX)
        val payloadFile = File(trashDir, "$token$PAYLOAD_SUFFIX")
        if (!payloadFile.isFile) return@mapNotNull null
        readTrashMeta(metaFile)?.let { doc -> TrashEntry(doc, payloadFile, metaFile) }
      }
  }

  private fun writeTrashMeta(file: File, doc: TrashedDocument) {
    val props = Properties().apply {
      setProperty(KEY_ID, doc.id.relativePath)
      setProperty(KEY_DISPLAY_NAME, doc.displayName)
      setProperty(KEY_ORIGINAL_PATH, doc.originalPath)
      setProperty(KEY_TRASHED_AT, doc.trashedAtEpochMillis.toString())
      setProperty(KEY_SIZE_BYTES, doc.sizeBytes.toString())
    }
    file.outputStream().buffered().use { out -> props.store(out, null) }
  }

  private fun readTrashMeta(file: File): TrashedDocument? {
    val props = Properties()
    file.inputStream().buffered().use { input -> props.load(input) }
    val id = props.getProperty(KEY_ID) ?: return null
    val displayName = props.getProperty(KEY_DISPLAY_NAME) ?: return null
    val originalPath = props.getProperty(KEY_ORIGINAL_PATH) ?: return null
    val trashedAt = props.getProperty(KEY_TRASHED_AT)?.toLongOrNull() ?: return null
    val sizeBytes = props.getProperty(KEY_SIZE_BYTES)?.toLongOrNull() ?: return null
    return TrashedDocument(
      id = DocumentId(id),
      displayName = displayName,
      originalPath = originalPath,
      trashedAtEpochMillis = trashedAt,
      sizeBytes = sizeBytes,
    )
  }

  private companion object {
    const val PAYLOAD_SUFFIX = ".bin"
    const val META_SUFFIX = ".meta"
    const val KEY_ID = "id"
    const val KEY_DISPLAY_NAME = "displayName"
    const val KEY_ORIGINAL_PATH = "originalPath"
    const val KEY_TRASHED_AT = "trashedAt"
    const val KEY_SIZE_BYTES = "sizeBytes"
  }
}
