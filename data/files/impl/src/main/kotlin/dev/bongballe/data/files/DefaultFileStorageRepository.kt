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
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultFileStorageRepository
internal constructor(
  private val rootProvider: StorageRootProvider,
  private val fileHasher: FileHasher,
  private val imageFingerprinter: ImageFingerprinter,
  private val ioContext: CoroutineContext,
  private val directoryDeleter: (File) -> Boolean = { it.deleteRecursively() },
  private val fileRenamer: (File, File) -> Boolean = { src, dst -> src.renameTo(dst) },
  private val onBeforeWalk: (suspend () -> Unit)? = null,
  private val onAfterWalk: (suspend () -> Unit)? = null,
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

  private val canonicalStorageRoot: File by lazy { rootProvider.externalStorageRoot.canonicalFile }
  private val canonicalStorageRootPath: Path by lazy { canonicalStorageRoot.toPath() }
  private val canonicalTrashDir: File by lazy { rootProvider.trashDirectory.canonicalFile }
  private val canonicalTrashPrefix: String by lazy { canonicalTrashDir.path + File.separator }
  private val snapshotState = AtomicReference<SnapshotState>(SnapshotState.Empty)
  private val snapshotVersions = AtomicLong(0L)
  private val mutationGeneration = AtomicLong(0L)
  private val trashMutationTail = AtomicReference<CompletableDeferred<Unit>?>(null)
  private val activePurgingDirs = ConcurrentHashMap.newKeySet<String>()

  override val scannedDocumentsVersion: Long
    get() = when (val state = checkNotNull(snapshotState.get())) {
      is SnapshotState.Ready -> state.snapshot.version
      is SnapshotState.Loading -> state.previous?.version ?: 0L
      SnapshotState.Empty -> 0L
    }

  override val hasFreshScanSnapshot: Boolean
    get() {
      val ready = snapshotState.get() as? SnapshotState.Ready ?: return false
      return ready.snapshot.generation == mutationGeneration.get()
    }

  override suspend fun getScannedDocuments(forceRefresh: Boolean): List<DocumentMetadata> =
    withContext(ioContext) {
      val minGen = if (forceRefresh) invalidateSnapshot() else mutationGeneration.get()
      while (true) {
        coroutineContext.ensureActive()
        when (val current = checkNotNull(snapshotState.get())) {
          is SnapshotState.Ready -> {
            if (current.snapshot.generation >= maxOf(minGen, mutationGeneration.get())) {
              return@withContext current.snapshot.documents
            }
            val loading = SnapshotState.Loading(
              deferred = CompletableDeferred(),
              previous = current.snapshot,
              startGen = mutationGeneration.get(),
            )
            if (snapshotState.compareAndSet(current, loading)) {
              return@withContext executeSnapshotScan(loading, previous = current.snapshot)
            }
          }
          is SnapshotState.Loading -> {
            val outcome = current.deferred.await()
            if (outcome is ScanOutcome.Success && current.startGen >= minGen) {
              return@withContext outcome.documents
            }
          }
          SnapshotState.Empty -> {
            val loading = SnapshotState.Loading(
              deferred = CompletableDeferred(),
              previous = null,
              startGen = mutationGeneration.get(),
            )
            if (snapshotState.compareAndSet(SnapshotState.Empty, loading)) {
              return@withContext executeSnapshotScan(loading, previous = null)
            }
          }
        }
      }
      @Suppress("UNREACHABLE_CODE")
      error("Unreachable")
    }

  override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> {
    val normalizedExclusions = excludedRelativeDirs
      .map { it.trim().trim('/') }
      .filter { it.isNotEmpty() }
      .toSet()
    if (normalizedExclusions == DEFAULT_NORMALIZED_EXCLUSIONS) {
      return getScannedDocuments(forceRefresh = true)
    }
    return withContext(ioContext) {
      walkPrimaryStorage(normalizedExclusions)
    }
  }

  private suspend fun executeSnapshotScan(
    loading: SnapshotState.Loading,
    previous: CachedSnapshot?,
  ): List<DocumentMetadata> {
    var completed = false
    return try {
      val docs = walkPrimaryStorage(DEFAULT_NORMALIZED_EXCLUSIONS)
      onAfterWalk?.invoke()
      val version = snapshotVersions.incrementAndGet()
      val next = SnapshotState.Ready(
        CachedSnapshot(
          documents = docs,
          version = version,
          generation = loading.startGen,
        ),
      )
      snapshotState.compareAndSet(loading, next)
      completed = true
      loading.deferred.complete(ScanOutcome.Success(docs))
      docs
    } catch (ce: CancellationException) {
      restoreAfterAbortedScan(loading, previous)
      completed = true
      loading.deferred.complete(ScanOutcome.Retry)
      throw ce
    } finally {
      if (!completed) {
        restoreAfterAbortedScan(loading, previous)
        loading.deferred.complete(ScanOutcome.Retry)
      }
    }
  }

  private fun restoreAfterAbortedScan(loading: SnapshotState.Loading, previous: CachedSnapshot?) {
    val fallback = previous?.let(SnapshotState::Ready) ?: SnapshotState.Empty
    snapshotState.compareAndSet(loading, fallback)
  }

  private fun invalidateSnapshot(): Long = mutationGeneration.incrementAndGet()

  private suspend fun walkPrimaryStorage(normalizedExclusions: Set<String>): List<DocumentMetadata> {
    val startMark = TimeSource.Monotonic.markNow()
    val root = canonicalStorageRoot
    val rootPath = canonicalStorageRootPath
    if (!root.isDirectory) return emptyList()
    if (!Files.isReadable(rootPath) || !root.canRead()) {
      throw java.nio.file.AccessDeniedException(rootPath.toString(), null, "Storage root is not readable.")
    }
    onBeforeWalk?.invoke()
    val callerContext = coroutineContext
    val results = mutableListOf<DocumentMetadata>()
    var failedCount = 0

    Files.walkFileTree(
      rootPath,
      object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
          callerContext.ensureActive()
          if (dir == rootPath) return FileVisitResult.CONTINUE
          val dirName = dir.fileName?.toString().orEmpty()
          if (dirName.isEmpty() || dirName.startsWith(".") || attrs.isSymbolicLink) {
            return FileVisitResult.SKIP_SUBTREE
          }
          val relativePath = rootPath.relativize(dir).toString().replace(File.separatorChar, '/')
          val excluded = normalizedExclusions.any { excludedDir ->
            relativePath == excludedDir || relativePath.startsWith("$excludedDir/")
          }
          return if (excluded) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
          callerContext.ensureActive()
          if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
          val name = file.fileName?.toString().orEmpty()
          if (name.isEmpty() || name.startsWith(".") || !Files.isReadable(file)) {
            return FileVisitResult.CONTINUE
          }
          val relativePath = rootPath.relativize(file).toString().replace(File.separatorChar, '/')
          results.add(
            DocumentMetadata(
              id = DocumentId(relativePath),
              displayName = name,
              type = DocumentTypeResolver.resolve(name),
              sizeBytes = attrs.size().coerceAtLeast(0L),
              lastModifiedEpochMillis = attrs.lastModifiedTime().toMillis(),
              extractionStatus = ExtractionStatus.PENDING,
            ),
          )
          return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
          callerContext.ensureActive()
          if (file == rootPath) {
            throw exc as? java.nio.file.AccessDeniedException
              ?: java.nio.file.AccessDeniedException(
                rootPath.toString(),
                null,
                exc.message ?: "Storage root unreadable",
              )
          }
          failedCount += 1
          return FileVisitResult.CONTINUE
        }
      },
    )

    val sorted = results.sortedWith(
      compareByDescending<DocumentMetadata> { it.lastModifiedEpochMillis }.thenBy { it.id.relativePath },
    )
    if (failedCount > 0) {
      logcat(LogPriority.WARN) { "Skipped unreadable entries during storage scan: failedCount=$failedCount" }
    }
    logcat(LogPriority.INFO) {
      "Scanned documents: excludedDirs=${normalizedExclusions.size}, found=${sorted.size}, " +
        "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    return sorted
  }

  override fun resolveFile(id: DocumentId): File {
    val normalizedRelative = id.relativePath.replace('\\', '/')
    val candidate = canonicalStorageRootPath.resolve(normalizedRelative).normalize()
    require(candidate != canonicalStorageRootPath && candidate.startsWith(canonicalStorageRootPath)) {
      "Path traversal outside external storage root is forbidden: ${id.relativePath}"
    }
    return candidate.toFile()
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
        invalidateSnapshot()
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
        invalidateSnapshot()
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
        invalidateSnapshot()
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
      val sourceCanonical = source.canonicalFile
      require(sourceCanonical.path.startsWith(canonicalStorageRoot.path + File.separator)) {
        "Path traversal outside external storage root is forbidden: ${id.relativePath}"
      }
      require(
        sourceCanonical != canonicalTrashDir &&
          !sourceCanonical.path.startsWith(canonicalTrashPrefix) &&
          !canonicalTrashDir.path.startsWith(sourceCanonical.path + File.separator),
      ) {
        "Cannot trash the trash directory or its contents: ${id.relativePath}"
      }
      if (!source.exists()) {
        throw FileNotFoundException("Cannot trash missing path: ${id.relativePath}")
      }
      val entryId = UUID.randomUUID().toString()
      val isDirectory = source.isDirectory
      val sizeBytes = computeEntrySize(source)
      val moved = serializeTrashTransition {
        val trashDir = canonicalTrashDir
        if (!trashDir.isDirectory) trashDir.mkdirs()
        val trashedPayload = File(trashDir, "$entryId$PAYLOAD_SUFFIX")
        val metaFile = File(trashDir, "$entryId$META_SUFFIX")
        // Write metadata BEFORE moving payload so a crash/low-disk error can never orphan the entry.
        writeTrashMeta(
          metaFile = metaFile,
          relativePath = id.relativePath,
          trashedAtEpochMillis = nowEpochMillis,
          sizeBytes = sizeBytes,
          isDirectory = isDirectory,
        )
        val ok = try {
          moveOrCopyAndDelete(source, trashedPayload)
        } catch (e: IOException) {
          logcat(LogPriority.ERROR) { "Trash move failed for ${id.relativePath}, rolling back meta: ${e.asLog()}" }
          metaFile.delete()
          throw e
        }
        if (!ok) {
          logcat(LogPriority.ERROR) { "Trash move returned false for ${id.relativePath}, rolling back meta" }
          metaFile.delete()
        }
        ok
      }
      if (!moved) {
        throw IOException("Failed to move ${source.path} to trash.")
      }

      invalidateSnapshot()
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
      val restored = serializeTrashTransition {
        val entry = findLatestTrashEntry(id)
        if (entry == null) {
          logcat(LogPriority.WARN) { "Restore failed: trash entry missing for ${id.relativePath}" }
          return@serializeTrashTransition false
        }
        if (!entry.payloadFile.exists()) {
          logcat(LogPriority.WARN) { "Restore failed: trash payload missing for ${id.relativePath}" }
          entry.metaFile.delete()
          return@serializeTrashTransition false
        }
        val target = resolveFile(id)
        require(target.canonicalFile.path.startsWith(canonicalStorageRoot.path + File.separator)) {
          "Path traversal outside external storage root is forbidden: ${id.relativePath}"
        }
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
        val ok = moveOrCopyAndDelete(entry.payloadFile, destination)
        if (ok) {
          entry.metaFile.delete()
          logcat(LogPriority.INFO) { "Restored document: path=${id.relativePath}, dest=${destination.name}" }
        } else {
          logcat(LogPriority.WARN) { "Restore move failed for ${id.relativePath}" }
        }
        ok
      }
      if (restored) {
        invalidateSnapshot()
      }
      restored
    }

  override suspend fun listTrashedDocuments(): List<TrashedDocument> =
    withContext(ioContext) {
      trashMutationTail.get()?.await()
      readAllTrashEntries()
        .map { it.document }
        .sortedByDescending { it.trashedAtEpochMillis }
    }

  override suspend fun emptyTrash(): Int =
    withContext(ioContext) {
      val plan = serializeTrashTransition {
        val trashDir = rootProvider.trashDirectory
        if (!trashDir.isDirectory || trashDir.listFiles().isNullOrEmpty()) {
          return@serializeTrashTransition TrashPurgePlan(stagedDir = null, fallbackPurged = 0)
        }
        val stagedDir = detachTrashDirectoryForPurge(trashDir)
        if (stagedDir != null) {
          TrashPurgePlan(stagedDir = stagedDir, fallbackPurged = 0)
        } else {
          val deleted = deleteTrashEntriesInPlace(readTrashEntriesFrom(trashDir))
          TrashPurgePlan(stagedDir = null, fallbackPurged = deleted)
        }
      }
      val purged = executePurgePlan(plan)
      if (purged > 0) {
        logcat(LogPriority.INFO) { "Emptied trash: count=$purged" }
      }
      purged
    }

  override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int =
    withContext(ioContext) {
      require(retentionMillis >= 0L) { "retentionMillis must be non-negative (got $retentionMillis)." }
      val plan = serializeTrashTransition {
        val trashDir = rootProvider.trashDirectory
        val allEntries = readTrashEntriesFrom(trashDir)
        val expired = allEntries.filter { nowEpochMillis - it.document.trashedAtEpochMillis >= retentionMillis }
        if (expired.isEmpty()) {
          return@serializeTrashTransition TrashPurgePlan(stagedDir = null, fallbackPurged = 0)
        }
        if (expired.size == allEntries.size) {
          val stagedDir = detachTrashDirectoryForPurge(trashDir)
          if (stagedDir != null) {
            TrashPurgePlan(stagedDir = stagedDir, fallbackPurged = 0, stagedCount = expired.size)
          } else {
            TrashPurgePlan(stagedDir = null, fallbackPurged = deleteTrashEntriesInPlace(expired))
          }
        } else {
          stagePartialTrashPurge(trashDir, expired)
        }
      }
      val purged = executePurgePlan(plan)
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
    relativePath: String,
    trashedAtEpochMillis: Long,
    sizeBytes: Long,
    isDirectory: Boolean,
  ) {
    val props = Properties().apply {
      setProperty(KEY_RELATIVE_PATH, relativePath)
      setProperty(KEY_TRASHED_AT, trashedAtEpochMillis.toString())
      setProperty(KEY_SIZE_BYTES, sizeBytes.toString())
      setProperty(KEY_IS_DIRECTORY, isDirectory.toString())
    }
    metaFile.outputStream().use { out ->
      props.store(out, null)
    }
  }

  private suspend fun <T> serializeTrashTransition(block: () -> T): T {
    val myTurn = CompletableDeferred<Unit>()
    val previous = trashMutationTail.getAndSet(myTurn)
    try {
      if (previous != null) {
        try {
          previous.await()
        } catch (ce: CancellationException) {
          withContext(NonCancellable) { previous.await() }
          throw ce
        }
      }
      return block()
    } finally {
      myTurn.complete(Unit)
      trashMutationTail.compareAndSet(myTurn, null)
    }
  }

  private fun detachTrashDirectoryForPurge(trashDir: File): File? {
    val parent = trashDir.parentFile ?: return null
    val stagingDir = File(parent, "${trashDir.name}$PURGING_DIR_MARKER${UUID.randomUUID()}")
    activePurgingDirs.add(stagingDir.name)
    var handedOff = false
    try {
      if (!fileRenamer(trashDir, stagingDir)) return null
      trashDir.mkdirs()
      handedOff = true
      return stagingDir
    } finally {
      if (!handedOff) {
        activePurgingDirs.remove(stagingDir.name)
      }
    }
  }

  private fun stagePartialTrashPurge(trashDir: File, expired: List<TrashEntry>): TrashPurgePlan {
    val parent = trashDir.parentFile
      ?: return TrashPurgePlan(stagedDir = null, fallbackPurged = deleteTrashEntriesInPlace(expired))
    val stagingDir = File(parent, "${trashDir.name}$PURGING_DIR_MARKER${UUID.randomUUID()}")
    activePurgingDirs.add(stagingDir.name)
    var handedOff = false
    try {
      if (!stagingDir.mkdirs()) {
        return TrashPurgePlan(stagedDir = null, fallbackPurged = deleteTrashEntriesInPlace(expired))
      }
      var stagedCount = 0
      var fallbackPurged = 0
      for (entry in expired) {
        val stagedPayload = File(stagingDir, entry.payloadFile.name)
        val stagedMeta = File(stagingDir, entry.metaFile.name)
        if (fileRenamer(entry.payloadFile, stagedPayload)) {
          if (!fileRenamer(entry.metaFile, stagedMeta)) {
            entry.metaFile.delete()
          }
          stagedCount++
        } else {
          entry.payloadFile.deleteRecursively()
          entry.metaFile.delete()
          fallbackPurged++
        }
      }
      return if (stagedCount == 0) {
        stagingDir.deleteRecursively()
        TrashPurgePlan(stagedDir = null, fallbackPurged = fallbackPurged)
      } else {
        handedOff = true
        TrashPurgePlan(stagedDir = stagingDir, fallbackPurged = fallbackPurged, stagedCount = stagedCount)
      }
    } finally {
      if (!handedOff) {
        activePurgingDirs.remove(stagingDir.name)
      }
    }
  }

  private fun deleteTrashEntriesInPlace(entries: List<TrashEntry>): Int {
    for (entry in entries) {
      entry.payloadFile.deleteRecursively()
      entry.metaFile.delete()
    }
    return entries.size
  }

  private fun executePurgePlan(plan: TrashPurgePlan): Int {
    val purged = if (plan.stagedDir != null) {
      try {
        val count = plan.stagedCount ?: readTrashEntriesFrom(plan.stagedDir).size
        if (!directoryDeleter(plan.stagedDir)) {
          logcat(LogPriority.WARN) { "Trash staging directory cleanup incomplete: ${plan.stagedDir.name}" }
        }
        count + plan.fallbackPurged
      } finally {
        activePurgingDirs.remove(plan.stagedDir.name)
      }
    } else {
      plan.fallbackPurged
    }
    sweepStalePurgingDirectories()
    return purged
  }

  private fun sweepStalePurgingDirectories() {
    val trashDir = rootProvider.trashDirectory
    val parent = trashDir.parentFile ?: return
    val prefix = "${trashDir.name}$PURGING_DIR_MARKER"
    val staleDirs = parent.listFiles { file ->
      file.isDirectory && file.name.startsWith(prefix) && file.name !in activePurgingDirs
    }.orEmpty()
    for (dir in staleDirs) {
      if (!activePurgingDirs.add(dir.name)) continue
      try {
        if (dir.exists() && !directoryDeleter(dir)) {
          logcat(LogPriority.WARN) { "Stale trash staging directory cleanup incomplete: ${dir.name}" }
        }
      } finally {
        activePurgingDirs.remove(dir.name)
      }
    }
  }

  private fun findLatestTrashEntry(id: DocumentId): TrashEntry? =
    readAllTrashEntries()
      .filter { it.document.id == id }
      .maxByOrNull { it.document.trashedAtEpochMillis }

  private fun readAllTrashEntries(): List<TrashEntry> = readTrashEntriesFrom(rootProvider.trashDirectory)

  private fun readTrashEntriesFrom(trashDir: File): List<TrashEntry> {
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

  private sealed interface SnapshotState {
    data object Empty : SnapshotState
    data class Loading(
      val deferred: CompletableDeferred<ScanOutcome>,
      val previous: CachedSnapshot?,
      val startGen: Long,
    ) : SnapshotState
    data class Ready(val snapshot: CachedSnapshot) : SnapshotState
  }

  private sealed interface ScanOutcome {
    data class Success(val documents: List<DocumentMetadata>) : ScanOutcome
    data object Retry : ScanOutcome
  }

  private data class CachedSnapshot(val documents: List<DocumentMetadata>, val version: Long, val generation: Long)

  private data class TrashEntry(val metaFile: File, val payloadFile: File, val document: TrashedDocument)

  private data class TrashPurgePlan(val stagedDir: File?, val fallbackPurged: Int, val stagedCount: Int? = null)

  private companion object {
    val DEFAULT_NORMALIZED_EXCLUSIONS: Set<String> =
      FileStorageRepository.DEFAULT_EXCLUDED_RELATIVE_DIRS
        .map { it.trim().trim('/') }
        .filter { it.isNotEmpty() }
        .toSet()
    const val META_SUFFIX = ".meta"
    const val PAYLOAD_SUFFIX = ".bin"
    const val PURGING_DIR_MARKER = ".purging-"
    const val KEY_RELATIVE_PATH = "relativePath"
    const val KEY_TRASHED_AT = "trashedAt"
    const val KEY_SIZE_BYTES = "sizeBytes"
    const val KEY_IS_DIRECTORY = "isDirectory"
  }
}
