package dev.bongballe.data.files

import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.ExtractionStatus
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
import kotlin.time.TimeSource
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@ContributesBinding(AppScope::class)
class DefaultFileStorageRepository
internal constructor(
  private val rootProvider: StorageRootProvider,
  private val fileHasher: FileHasher,
  private val imageFingerprinter: ImageFingerprinter,
  private val ioContext: CoroutineContext,
  private val directoryDeleter: (File) -> Boolean = { it.deleteRecursively() },
  private val fileRenamer: (File, File) -> Boolean = { src, dst -> src.renameTo(dst) },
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

  override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> =
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      val storageRoot = rootProvider.externalStorageRoot.canonicalFile
      if (!storageRoot.isDirectory) return@withContext emptyList()
      val rootPrefix = storageRoot.path + File.separator
      val normalizedExclusions = excludedRelativeDirs
        .map { it.trim().trim('/') }
        .filter { it.isNotEmpty() }
      val results = mutableListOf<DocumentMetadata>()

      storageRoot.walkTopDown()
        .onEnter { dir ->
          if (dir == storageRoot) return@onEnter true
          if (dir.name.startsWith(".")) return@onEnter false
          val canonical = dir.canonicalFile
          if (!canonical.path.startsWith(rootPrefix)) return@onEnter false
          val relativePath = canonical.relativeTo(storageRoot).invariantSeparatorsPath
          normalizedExclusions.none { excluded ->
            relativePath == excluded || relativePath.startsWith("$excluded/")
          }
        }
        .filter { it.isFile && !it.name.startsWith(".") && it.canRead() }
        .forEach { file ->
          val canonical = file.canonicalFile
          if (!canonical.path.startsWith(rootPrefix)) return@forEach
          val relativePath = canonical.relativeTo(storageRoot).invariantSeparatorsPath
          results.add(
            DocumentMetadata(
              id = DocumentId(relativePath),
              displayName = file.name,
              type = DocumentTypeResolver.resolve(file.name),
              sizeBytes = file.length().coerceAtLeast(0L),
              lastModifiedEpochMillis = file.lastModified(),
              extractionStatus = ExtractionStatus.PENDING,
            ),
          )
        }
      val sorted = results.sortedByDescending { it.lastModifiedEpochMillis }
      logcat(LogPriority.INFO) {
        "Scanned documents: excludedDirs=${normalizedExclusions.size}, found=${sorted.size}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      sorted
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
        logcat(LogPriority.WARN) { "Rejected invalid rename target for ${file.name}" }
        return@withContext null
      }
      val parent = file.parentFile
      if (parent == null) {
        logcat(LogPriority.WARN) { "Cannot rename file without parent: ${file.name}" }
        return@withContext null
      }
      val target = File(parent, sanitized)
      if (target == file) return@withContext file
      if (target.exists()) {
        logcat(LogPriority.WARN) { "Rename collision: ${file.name} -> ${target.name}" }
        return@withContext null
      }
      if (file.renameTo(target)) {
        logcat(LogPriority.INFO) { "Renamed file: ${file.name} -> ${target.name}" }
        target
      } else {
        logcat(LogPriority.WARN) { "Rename failed: ${file.name} -> ${target.name}" }
        null
      }
    }

  override suspend fun moveFile(file: File, targetDirectory: File): File? =
    withContext(ioContext) {
      if (!file.exists() || !targetDirectory.isDirectory) {
        logcat(LogPriority.WARN) {
          "Move rejected: sourceExists=${file.exists()}, destIsDir=${targetDirectory.isDirectory}"
        }
        return@withContext null
      }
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
      val target = uniqueDestination(canonicalDestDir, file.name, isDirectory = canonicalSource.isDirectory)
      if (moveOrCopyAndDelete(canonicalSource, target)) {
        logcat(LogPriority.INFO) { "Moved file: ${file.name} -> ${target.name}" }
        target
      } else {
        logcat(LogPriority.WARN) { "Move failed: ${file.name} -> ${target.name}" }
        null
      }
    }

  override suspend fun copyFile(file: File, targetDirectory: File): File? =
    withContext(ioContext) {
      if (!file.exists() || !targetDirectory.isDirectory) {
        logcat(LogPriority.WARN) {
          "Copy rejected: sourceExists=${file.exists()}, destIsDir=${targetDirectory.isDirectory}"
        }
        return@withContext null
      }
      val canonicalSource = file.canonicalFile
      val canonicalDestDir = targetDirectory.canonicalFile
      if (canonicalSource.isDirectory) {
        val selfPrefix = canonicalSource.path + File.separator
        require(canonicalDestDir != canonicalSource && !canonicalDestDir.path.startsWith(selfPrefix)) {
          "Cannot copy directory '${file.name}' into itself or its subdirectory."
        }
      }
      val target = uniqueDestination(canonicalDestDir, file.name, isDirectory = canonicalSource.isDirectory)
      try {
        if (canonicalSource.isDirectory) {
          canonicalSource.copyRecursively(target, overwrite = false)
        } else {
          canonicalSource.copyTo(target, overwrite = false)
        }
        logcat(LogPriority.INFO) { "Copied file: ${file.name} -> ${target.name}" }
        target
      } catch (e: IOException) {
        logcat(LogPriority.WARN) { "Copy failed (${file.name} -> ${target.name}): ${e.asLog()}" }
        target.deleteRecursively()
        null
      }
    }

  override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument =
    withContext(ioContext) {
      val source = resolveFile(id)
      val trashCanonical = rootProvider.trashDirectory.canonicalFile
      val trashPrefix = trashCanonical.path + File.separator
      val sourcePrefix = source.path + File.separator
      require(
        source != trashCanonical &&
          !source.path.startsWith(trashPrefix) &&
          !trashCanonical.path.startsWith(sourcePrefix),
      ) {
        "Cannot trash the trash directory or its contents: ${id.relativePath}"
      }
      if (!source.exists()) {
        throw FileNotFoundException("Cannot trash missing path: ${id.relativePath}")
      }
      val trashDir = rootProvider.trashDirectory.apply { mkdirs() }
      val entryId = UUID.randomUUID().toString()
      val trashedPayload = File(trashDir, "$entryId$PAYLOAD_SUFFIX")
      val metaFile = File(trashDir, "$entryId$META_SUFFIX")
      val isDirectory = source.isDirectory
      val sizeBytes = computeEntrySize(source)

      // Write metadata BEFORE moving payload so a crash/low-disk error can never orphan the entry.
      writeTrashMeta(
        metaFile = metaFile,
        entryId = entryId,
        relativePath = id.relativePath,
        trashedAtEpochMillis = nowEpochMillis,
        sizeBytes = sizeBytes,
        isDirectory = isDirectory,
      )
      val moved = try {
        moveOrCopyAndDelete(source, trashedPayload)
      } catch (e: IOException) {
        logcat(LogPriority.ERROR) { "Trash move failed for ${id.relativePath}, rolling back meta: ${e.asLog()}" }
        metaFile.delete()
        throw e
      }
      if (!moved) {
        logcat(LogPriority.ERROR) { "Trash move returned false for ${id.relativePath}, rolling back meta" }
        metaFile.delete()
        throw IOException("Failed to move ${source.path} to trash.")
      }

      logcat(LogPriority.INFO) { "Trashed document: path=${id.relativePath}, bytes=$sizeBytes" }
      TrashedDocument(
        id = id,
        displayName = source.name,
        originalPath = id.relativePath,
        trashedAtEpochMillis = nowEpochMillis,
        sizeBytes = sizeBytes,
        isDirectory = isDirectory,
      )
    }

  override suspend fun restoreDocument(id: DocumentId): Boolean =
    withContext(ioContext) {
      val entry = findLatestTrashEntry(id)
      if (entry == null) {
        logcat(LogPriority.WARN) { "Restore failed: trash entry missing for ${id.relativePath}" }
        return@withContext false
      }
      if (!entry.payloadFile.exists()) {
        logcat(LogPriority.WARN) { "Restore failed: trash payload missing for ${id.relativePath}" }
        entry.metaFile.delete()
        return@withContext false
      }
      val target = resolveFile(id)
      target.parentFile?.mkdirs()
      val destination = if (target.exists()) {
        uniqueDestination(
          requireNotNull(target.parentFile),
          target.name,
          isDirectory = entry.document.isDirectory,
        )
      } else {
        target
      }
      val restored = moveOrCopyAndDelete(entry.payloadFile, destination)
      if (restored) {
        entry.metaFile.delete()
        logcat(LogPriority.INFO) { "Restored document: path=${id.relativePath}, dest=${destination.name}" }
      } else {
        logcat(LogPriority.WARN) { "Restore move failed for ${id.relativePath}" }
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
          entry.payloadFile.deleteRecursively()
          entry.metaFile.delete()
          purged++
        }
      }
      if (purged > 0) {
        logcat(LogPriority.INFO) { "Purged expired trash entries: count=$purged" }
      }
      purged
    }

  private fun computeEntrySize(file: File): Long =
    if (file.isDirectory) {
      file.walkTopDown().filter { it.isFile }.sumOf { it.length().coerceAtLeast(0L) }
    } else {
      file.length().coerceAtLeast(0L)
    }

  private fun moveOrCopyAndDelete(source: File, target: File): Boolean {
    if (fileRenamer(source, target)) return true
    if (source.isDirectory) {
      val copied = try {
        source.copyRecursively(target, overwrite = false)
      } catch (e: IOException) {
        logcat(LogPriority.WARN) { "Fallback directory copy failed (${source.name} -> ${target.name}): ${e.asLog()}" }
        target.deleteRecursively()
        return false
      }
      if (!copied) {
        logcat(LogPriority.WARN) { "Fallback directory copy returned false: ${source.name} -> ${target.name}" }
        target.deleteRecursively()
        return false
      }
      // Copy succeeded; never delete target if source cleanup fails or stops midway.
      val deleted = try {
        directoryDeleter(source)
      } catch (e: IOException) {
        logcat(LogPriority.WARN) {
          "Source directory cleanup threw after copy; keeping intact copy at ${target.name}: ${e.asLog()}"
        }
        false
      }
      if (!deleted) {
        logcat(LogPriority.WARN) {
          "Source directory cleanup incomplete after copy; keeping intact copy at ${target.name}"
        }
      }
      return true
    }
    return try {
      source.copyTo(target, overwrite = false)
      val deleted = source.delete()
      if (!deleted) {
        logcat(LogPriority.WARN) { "Failed to delete source file after copy, rolling back: ${source.name}" }
        target.delete()
      }
      deleted
    } catch (e: IOException) {
      logcat(LogPriority.WARN) { "moveOrCopyAndDelete failed (${source.name} -> ${target.name}): ${e.asLog()}" }
      target.deleteRecursively()
      false
    }
  }

  private fun uniqueDestination(directory: File, desiredName: String, isDirectory: Boolean = false): File {
    val initial = File(directory, desiredName)
    if (!initial.exists()) return initial
    val dotIndex = if (isDirectory) -1 else desiredName.lastIndexOf('.')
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
    isDirectory: Boolean,
  ) {
    val props = Properties().apply {
      setProperty(KEY_ENTRY_ID, entryId)
      setProperty(KEY_RELATIVE_PATH, relativePath)
      setProperty(KEY_TRASHED_AT, trashedAtEpochMillis.toString())
      setProperty(KEY_SIZE_BYTES, sizeBytes.toString())
      setProperty(KEY_IS_DIRECTORY, isDirectory.toString())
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
      val isDirectory = props.getProperty(KEY_IS_DIRECTORY)?.toBooleanStrictOrNull() ?: false
      if (relativePath.isNullOrBlank() || trashedAt == null || sizeBytes == null) {
        logcat(LogPriority.WARN) { "Incomplete trash metadata entry: ${metaFile.name}" }
        null
      } else {
        val baseId = metaFile.name.removeSuffix(META_SUFFIX)
        val payloadFile = File(trashDir, "$baseId$PAYLOAD_SUFFIX")
        if (!payloadFile.exists()) {
          logcat(LogPriority.WARN) { "Missing trash payload for metadata entry: ${metaFile.name}" }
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
              isDirectory = isDirectory || payloadFile.isDirectory,
            ),
          )
        }
      }
    } catch (e: IOException) {
      logcat(LogPriority.WARN) { "Failed to read trash metadata ${metaFile.name}: ${e.asLog()}" }
      null
    } catch (e: IllegalArgumentException) {
      logcat(LogPriority.WARN) { "Invalid trash metadata ${metaFile.name}: ${e.asLog()}" }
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
    const val KEY_IS_DIRECTORY = "isDirectory"
  }
}
