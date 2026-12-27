package dev.bongballe.data.files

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
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

@ContributesBinding(AppScope::class)
class DefaultFileStorageRepository
internal constructor(
  private val rootProvider: StorageRootProvider,
  private val fileHasher: FileHasher,
  private val imageFingerprinter: ImageFingerprinter,
  private val ioContext: CoroutineContext,
) : FileStorageRepository {

  @Inject
  constructor(
    rootProvider: StorageRootProvider,
    imageFingerprinter: ImageFingerprinter,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    rootProvider = rootProvider,
    fileHasher = FileHasher(),
    imageFingerprinter = imageFingerprinter,
    ioContext = ioContext,
  )

  override suspend fun scanDocuments(roots: Set<ScanRoot>): List<DocumentMetadata> =
    withContext(ioContext) {
      val storageRoot = rootProvider.externalStorageRoot.canonicalFile
      val results = mutableListOf<DocumentMetadata>()

      for (root in roots) {
        val dir = File(storageRoot, root.relativeDir)
        if (!dir.isDirectory) continue

        dir.walkTopDown()
          .onEnter { !it.name.startsWith(".") }
          .filter { it.isFile && !it.name.startsWith(".") }
          .forEach { file ->
            val type = DocumentTypeResolver.resolve(file.name)
            if (type != DocumentType.OTHER) {
              val relativePath = file.canonicalFile.relativeTo(storageRoot).invariantSeparatorsPath
              results.add(
                DocumentMetadata(
                  id = DocumentId(relativePath),
                  displayName = file.name,
                  type = type,
                  scanRoot = root,
                  sizeBytes = file.length().coerceAtLeast(0L),
                  lastModifiedEpochMillis = file.lastModified(),
                ),
              )
            }
          }
      }
      results.sortedByDescending { it.lastModifiedEpochMillis }
    }

  override fun resolveFile(id: DocumentId): File {
    val storageRoot = rootProvider.externalStorageRoot.canonicalFile
    val candidate = File(storageRoot, id.relativePath).canonicalFile
    val rootPrefix = storageRoot.path + File.separator
    require(candidate.path.startsWith(rootPrefix)) {
      "Path traversal outside external storage root is forbidden: ${id.relativePath}"
    }
    return candidate
  }

  override suspend fun computeSha256(id: DocumentId): String =
    withContext(ioContext) {
      fileHasher.sha256Hex(resolveFile(id))
    }

  override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? =
    withContext(ioContext) {
      imageFingerprinter.fingerprint(resolveFile(id))
    }

  override suspend fun listDirectory(directory: File): List<File> =
    withContext(ioContext) {
      val children = directory.listFiles()?.toList().orEmpty()
      children.sortedWith(
        compareByDescending<File> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
      )
    }

  override suspend fun renameFile(file: File, newName: String): File? =
    withContext(ioContext) {
      val sanitized = newName.trim()
      if (sanitized.isEmpty() || sanitized.contains('/') || sanitized.contains('\\')) {
        return@withContext null
      }
      val parent = file.parentFile ?: return@withContext null
      val target = File(parent, sanitized)
      if (target == file) return@withContext file
      if (target.exists()) return@withContext null
      if (file.renameTo(target)) target else null
    }

  override suspend fun moveFile(file: File, targetDirectory: File): File? =
    withContext(ioContext) {
      if (!file.exists() || !targetDirectory.isDirectory) return@withContext null
      val canonicalSource = file.canonicalFile
      val canonicalDestDir = targetDirectory.canonicalFile
      // Moving into its own parent directory is a no-op.
      if (canonicalSource.parentFile == canonicalDestDir) return@withContext file
      // Prevent moving a directory into itself or any of its descendants.
      if (canonicalSource.isDirectory) {
        val selfPrefix = canonicalSource.path + File.separator
        require(canonicalDestDir != canonicalSource && !canonicalDestDir.path.startsWith(selfPrefix)) {
          "Cannot move directory '${file.name}' into itself or its subdirectory."
        }
      }
      val target = uniqueDestination(canonicalDestDir, file.name)
      if (moveOrCopyAndDelete(canonicalSource, target)) target else null
    }

  override suspend fun copyFile(file: File, targetDirectory: File): File? =
    withContext(ioContext) {
      if (!file.exists() || !targetDirectory.isDirectory) return@withContext null
      val canonicalSource = file.canonicalFile
      val canonicalDestDir = targetDirectory.canonicalFile
      if (canonicalSource.isDirectory) {
        val selfPrefix = canonicalSource.path + File.separator
        require(canonicalDestDir != canonicalSource && !canonicalDestDir.path.startsWith(selfPrefix)) {
          "Cannot copy directory '${file.name}' into itself or its subdirectory."
        }
      }
      val target = uniqueDestination(canonicalDestDir, file.name)
      try {
        if (canonicalSource.isDirectory) {
          canonicalSource.copyRecursively(target, overwrite = false)
        } else {
          canonicalSource.copyTo(target, overwrite = false)
        }
        target
      } catch (_: IOException) {
        target.deleteRecursively()
        null
      }
    }

  override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument =
    withContext(ioContext) {
      val source = resolveFile(id)
      if (!source.isFile) {
        throw FileNotFoundException("Cannot trash missing file: ${id.relativePath}")
      }
      val trashDir = rootProvider.trashDirectory.apply { mkdirs() }
      val entryId = UUID.randomUUID().toString()
      val trashedPayload = File(trashDir, "$entryId$PAYLOAD_SUFFIX")
      val metaFile = File(trashDir, "$entryId$META_SUFFIX")
      val sizeBytes = source.length().coerceAtLeast(0L)

      // Write metadata BEFORE moving payload so a crash/low-disk error can never orphan the file.
      writeTrashMeta(
        metaFile = metaFile,
        entryId = entryId,
        relativePath = id.relativePath,
        trashedAtEpochMillis = nowEpochMillis,
        sizeBytes = sizeBytes,
      )
      val moved = try {
        moveOrCopyAndDelete(source, trashedPayload)
      } catch (e: IOException) {
        metaFile.delete()
        throw e
      }
      if (!moved) {
        metaFile.delete()
        throw IOException("Failed to move ${source.path} to trash.")
      }

      TrashedDocument(
        id = id,
        displayName = source.name,
        originalPath = id.relativePath,
        trashedAtEpochMillis = nowEpochMillis,
        sizeBytes = sizeBytes,
      )
    }

  override suspend fun restoreDocument(id: DocumentId): Boolean =
    withContext(ioContext) {
      val entry = findLatestTrashEntry(id) ?: return@withContext false
      if (!entry.payloadFile.isFile) {
        entry.metaFile.delete()
        return@withContext false
      }
      val target = resolveFile(id)
      target.parentFile?.mkdirs()
      val destination = if (target.exists()) {
        uniqueDestination(requireNotNull(target.parentFile), target.name)
      } else {
        target
      }
      val restored = moveOrCopyAndDelete(entry.payloadFile, destination)
      if (restored) {
        entry.metaFile.delete()
      }
      restored
    }

  override suspend fun listTrashedDocuments(): List<TrashedDocument> =
    withContext(ioContext) {
      readAllTrashEntries()
        .map { it.document }
        .sortedByDescending { it.trashedAtEpochMillis }
    }

  override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int =
    withContext(ioContext) {
      require(retentionMillis >= 0L) { "retentionMillis must be non-negative (got $retentionMillis)." }
      var purged = 0
      for (entry in readAllTrashEntries()) {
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
      if (source.isDirectory) {
        if (!source.copyRecursively(target, overwrite = false)) {
          target.deleteRecursively()
          return false
        }
        val deleted = source.deleteRecursively()
        if (!deleted) {
          target.deleteRecursively()
        }
        deleted
      } else {
        source.copyTo(target, overwrite = false)
        val deleted = source.delete()
        if (!deleted) {
          target.delete()
        }
        deleted
      }
    } catch (_: IOException) {
      target.deleteRecursively()
      false
    }
  }

  private fun uniqueDestination(directory: File, desiredName: String): File {
    val initial = File(directory, desiredName)
    if (!initial.exists()) return initial
    val dotIndex = desiredName.lastIndexOf('.')
    val base = if (dotIndex > 0) desiredName.substring(0, dotIndex) else desiredName
    val ext = if (dotIndex > 0) desiredName.substring(dotIndex) else ""
    var counter = 1
    while (true) {
      val candidate = File(directory, "$base ($counter)$ext")
      if (!candidate.exists()) return candidate
      counter++
    }
  }

  private fun writeTrashMeta(
    metaFile: File,
    entryId: String,
    relativePath: String,
    trashedAtEpochMillis: Long,
    sizeBytes: Long,
  ) {
    val props = Properties().apply {
      setProperty(KEY_ENTRY_ID, entryId)
      setProperty(KEY_RELATIVE_PATH, relativePath)
      setProperty(KEY_TRASHED_AT, trashedAtEpochMillis.toString())
      setProperty(KEY_SIZE_BYTES, sizeBytes.toString())
    }
    metaFile.outputStream().use { out ->
      props.store(out, null)
    }
  }

  private fun findLatestTrashEntry(id: DocumentId): TrashEntry? =
    readAllTrashEntries()
      .filter { it.document.id == id }
      .maxByOrNull { it.document.trashedAtEpochMillis }

  private fun readAllTrashEntries(): List<TrashEntry> {
    val trashDir = rootProvider.trashDirectory
    if (!trashDir.isDirectory) return emptyList()
    val metaFiles = trashDir.listFiles { _, name -> name.endsWith(META_SUFFIX) }.orEmpty()
    val entries = mutableListOf<TrashEntry>()
    for (metaFile in metaFiles) {
      val parsed = parseTrashEntry(trashDir, metaFile)
      if (parsed != null) entries.add(parsed)
    }
    return entries
  }

  private fun parseTrashEntry(trashDir: File, metaFile: File): TrashEntry? =
    try {
      val props = Properties().apply {
        metaFile.inputStream().use { load(it) }
      }
      val relativePath = props.getProperty(KEY_RELATIVE_PATH)
      val trashedAt = props.getProperty(KEY_TRASHED_AT)?.toLongOrNull()
      val sizeBytes = props.getProperty(KEY_SIZE_BYTES)?.toLongOrNull()
      if (relativePath.isNullOrBlank() || trashedAt == null || sizeBytes == null) {
        null
      } else {
        val baseId = metaFile.name.removeSuffix(META_SUFFIX)
        val payloadFile = File(trashDir, "$baseId$PAYLOAD_SUFFIX")
        if (!payloadFile.isFile) {
          null
        } else {
          TrashEntry(
            metaFile = metaFile,
            payloadFile = payloadFile,
            document = TrashedDocument(
              id = DocumentId(relativePath),
              displayName = relativePath.substringAfterLast('/'),
              originalPath = relativePath,
              trashedAtEpochMillis = trashedAt,
              sizeBytes = sizeBytes,
            ),
          )
        }
      }
    } catch (_: IOException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    }

  private data class TrashEntry(val metaFile: File, val payloadFile: File, val document: TrashedDocument)

  private companion object {
    const val META_SUFFIX = ".meta"
    const val PAYLOAD_SUFFIX = ".bin"
    const val KEY_ENTRY_ID = "entryId"
    const val KEY_RELATIVE_PATH = "relativePath"
    const val KEY_TRASHED_AT = "trashedAt"
    const val KEY_SIZE_BYTES = "sizeBytes"
  }
}
