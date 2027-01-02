package dev.bongballe.data.files

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileStorageRepositoryTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private lateinit var storageRoot: File
  private lateinit var trashDir: File
  private lateinit var repository: DefaultFileStorageRepository

  @Before
  fun setUp() {
    storageRoot = tempFolder.newFolder("external_storage")
    trashDir = File(storageRoot, ".semantic_file_manager_trash")
    repository = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
    )
  }

  @Test
  fun scanDocuments_walksAllPrimaryStorageExcludesHiddenAndExcludedDirsAndIncludesOtherTypes(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val customDir = File(storageRoot, "Taxes").apply { mkdirs() }
    val androidData = File(storageRoot, "Android/data/com.example").apply { mkdirs() }
    val androidMedia = File(storageRoot, "Android/media/org.thoughtcrime.securesms").apply { mkdirs() }

    File(docsDir, "lease.pdf").writeText("pdf bytes")
    File(docsDir, ".hidden.pdf").writeText("hidden file")
    File(docsDir, ".thumbnails").apply { mkdirs() }.let { dir ->
      File(dir, "thumb.png").writeText("ignored thumbnail")
    }
    File(docsDir, "archive.zip").writeText("kept for metadata index")
    File(customDir, "return.pdf").writeText("custom folder pdf")
    File(storageRoot, "notes.csv").writeText("a,b\n1,2")
    File(androidData, "private.pdf").writeText("excluded")
    File(androidMedia, "signal_note.txt").writeText("included media")
    File(trashDir, "trashed.bin").apply { parentFile?.mkdirs() }.writeText("ignored trash")

    val scanned = repository.scanDocuments()
    assertThat(scanned.map { it.id.relativePath }).containsExactly(
      "Documents/lease.pdf",
      "Documents/archive.zip",
      "Taxes/return.pdf",
      "notes.csv",
      "Android/media/org.thoughtcrime.securesms/signal_note.txt",
    )
    assertThat(scanned.first { it.id.relativePath == "Documents/archive.zip" }.type).isEqualTo(DocumentType.OTHER)
    assertThat(scanned.first { it.id.relativePath == "notes.csv" }.type).isEqualTo(DocumentType.TEXT)
  }

  @Test
  fun resolveFile_enforcesStorageContainment() {
    assertThrows(IllegalArgumentException::class.java) {
      repository.resolveFile(DocumentId("Documents/../../etc/passwd"))
    }
    val inside = File(storageRoot, "Taxes/2026.pdf").canonicalFile
    assertThat(repository.resolveFile(DocumentId("Taxes/2026.pdf"))).isEqualTo(inside)
  }

  @Test
  fun moveFile_handlesSameParentNoOpAndRejectsMovingDirectoryIntoItself(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val nested = File(docsDir, "nested").apply { mkdirs() }
    val file = File(docsDir, "report.pdf").apply { writeText("content") }

    // Moving into its own parent is a no-op (no "report (1).pdf" created).
    val sameParent = repository.moveFile(file, docsDir)
    assertThat(sameParent?.canonicalFile).isEqualTo(file.canonicalFile)
    assertThat(File(docsDir, "report (1).pdf").exists()).isFalse()

    // Moving a directory into its own subdirectory is forbidden.
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.moveFile(docsDir, nested) }
    }
  }

  @Test
  fun trashRestoreAndPurge_handlesFilesDirectoriesDuplicatePathsAndCorruptMetaIsolation(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val target = File(docsDir, "bill.pdf")
    val docId = DocumentId("Documents/bill.pdf")

    target.writeText("first version")
    repository.trashDocument(docId, nowEpochMillis = 1_000L)
    assertThat(target.exists()).isFalse()

    // Trash a second file at the same path without colliding with the first trash entry.
    target.writeText("second version")
    repository.trashDocument(docId, nowEpochMillis = 2_000L)
    assertThat(target.exists()).isFalse()

    // Trash a directory with nested contents.
    val folder = File(storageRoot, "OldProject").apply { mkdirs() }
    File(folder, "readme.txt").writeText("hello folder")
    val folderEntry = repository.trashDocument(DocumentId("OldProject"), nowEpochMillis = 3_000L)
    assertThat(folderEntry.isDirectory).isTrue()
    assertThat(folderEntry.sizeBytes).isEqualTo("hello folder".length.toLong())
    assertThat(folder.exists()).isFalse()

    // Inject a corrupt .meta file to verify isolation.
    File(trashDir, "corrupt.meta").writeText("relativePath=\ntrashedAt=not_a_number\n")

    val trashed = repository.listTrashedDocuments()
    assertThat(trashed).hasSize(3)
    assertThat(trashed[0].id).isEqualTo(DocumentId("OldProject"))
    assertThat(trashed[0].isDirectory).isTrue()

    // Restoring recovers the latest version of the file and the full directory.
    assertThat(repository.restoreDocument(docId)).isTrue()
    assertThat(target.readText()).isEqualTo("second version")
    assertThat(repository.restoreDocument(DocumentId("OldProject"))).isTrue()
    assertThat(File(folder, "readme.txt").readText()).isEqualTo("hello folder")

    // Purging removes the remaining expired entry.
    val purged = repository.purgeExpiredTrash(nowEpochMillis = 50_000L, retentionMillis = 10_000L)
    assertThat(purged).isEqualTo(1)
    assertThat(repository.listTrashedDocuments()).isEmpty()
  }

  @Test
  fun computeSha256_matchesKnownDigest(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "hello.txt").writeText("hello")

    val digest = repository.computeSha256(DocumentId("Documents/hello.txt"))
    assertThat(digest).isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824")
  }

  @Test
  fun trashDocument_rejectsTrashDirectoryAndItsContents() {
    trashDir.mkdirs()
    File(trashDir, "entry.bin").writeText("data")

    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.trashDocument(DocumentId(".semantic_file_manager_trash")) }
    }
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.trashDocument(DocumentId(".semantic_file_manager_trash/entry.bin")) }
    }
  }

  @Test
  fun moveFile_whenDirectorySourceDeleteFailsAfterCopy_keepsCopiedTargetIntact(): Unit = runBlocking {
    val sourceDir = File(storageRoot, "Photos").apply { mkdirs() }
    File(sourceDir, "kept.txt").writeText("precious data")
    val destParent = File(storageRoot, "Archive").apply { mkdirs() }

    val repoWithFailingDelete = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
      directoryDeleter = { false },
      fileRenamer = { _, _ -> false },
    )

    val moved = repoWithFailingDelete.moveFile(sourceDir, destParent)
    assertThat(moved).isNotNull()
    assertThat(File(destParent, "Photos/kept.txt").readText()).isEqualTo("precious data")

    // Verify trashDocument also keeps metadata and payload intact when source cleanup fails.
    val trashed = repoWithFailingDelete.trashDocument(DocumentId("Archive/Photos"), nowEpochMillis = 5_000L)
    assertThat(trashed.isDirectory).isTrue()
    assertThat(repoWithFailingDelete.listTrashedDocuments()).hasSize(1)
    assertThat(repoWithFailingDelete.restoreDocument(DocumentId("Archive/Photos"))).isTrue()
    assertThat(File(destParent, "Photos (1)/kept.txt").readText()).isEqualTo("precious data")
  }

  @Test
  fun restoreDocument_collidingFolderWithDot_appendsSuffixAfterFullName(): Unit = runBlocking {
    val original = File(storageRoot, "Release.v1").apply { mkdirs() }
    File(original, "notes.txt").writeText("trashed copy")
    repository.trashDocument(DocumentId("Release.v1"), nowEpochMillis = 1_000L)

    val replacement = File(storageRoot, "Release.v1").apply { mkdirs() }
    File(replacement, "notes.txt").writeText("new copy")

    assertThat(repository.restoreDocument(DocumentId("Release.v1"))).isTrue()
    assertThat(File(replacement, "notes.txt").readText()).isEqualTo("new copy")
    assertThat(File(storageRoot, "Release.v1 (1)/notes.txt").readText()).isEqualTo("trashed copy")
  }

  @Test
  fun trashDocument_rejectsAncestorDirectoryContainingTrashDirectory() {
    val parentOfTrash = File(storageRoot, "AppFolder").apply { mkdirs() }
    val nestedTrashDir = File(parentOfTrash, ".trash").apply { mkdirs() }
    val repoWithNestedTrash = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = nestedTrashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
    )

    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repoWithNestedTrash.trashDocument(DocumentId("AppFolder")) }
    }
  }

  @Test
  fun getScannedDocuments_cachesSnapshotSharesScanDocumentsAndInvalidatesOnMutations(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val archiveDir = File(storageRoot, "Archive").apply { mkdirs() }
    val first = File(docsDir, "first.pdf").apply { writeText("one") }

    assertThat(repository.hasFreshScanSnapshot).isFalse()
    assertThat(repository.scannedDocumentsVersion).isEqualTo(0L)

    val initial = repository.getScannedDocuments()
    assertThat(initial.map { it.id.relativePath }).containsExactly("Documents/first.pdf")
    val v1 = repository.scannedDocumentsVersion
    assertThat(v1).isGreaterThan(0L)
    assertThat(repository.hasFreshScanSnapshot).isTrue()

    // Adding a file externally does not re-walk while the snapshot is fresh.
    File(docsDir, "external.pdf").writeText("two")
    val cached = repository.getScannedDocuments()
    assertThat(cached.map { it.id.relativePath }).containsExactly("Documents/first.pdf")
    assertThat(repository.scannedDocumentsVersion).isEqualTo(v1)

    // scanDocuments() with default exclusions refreshes and updates the shared snapshot.
    val refreshedByScan = repository.scanDocuments()
    assertThat(refreshedByScan.map { it.id.relativePath })
      .containsExactly("Documents/first.pdf", "Documents/external.pdf")
    val v2 = repository.scannedDocumentsVersion
    assertThat(v2).isGreaterThan(v1)
    assertThat(repository.getScannedDocuments().map { it.id.relativePath })
      .containsExactly("Documents/first.pdf", "Documents/external.pdf")

    // Mutations invalidate the snapshot so the next read reflects the change.
    val renamed = repository.renameFile(first, "renamed.pdf")!!
    assertThat(repository.hasFreshScanSnapshot).isFalse()
    assertThat(repository.getScannedDocuments().map { it.id.relativePath })
      .containsExactly("Documents/renamed.pdf", "Documents/external.pdf")

    val copied = repository.copyFile(renamed, archiveDir)!!
    assertThat(repository.hasFreshScanSnapshot).isFalse()
    assertThat(repository.getScannedDocuments().map { it.id.relativePath })
      .containsExactly("Documents/renamed.pdf", "Documents/external.pdf", "Archive/renamed.pdf")

    repository.moveFile(copied, docsDir)!!
    assertThat(repository.hasFreshScanSnapshot).isFalse()
    assertThat(repository.getScannedDocuments().map { it.id.relativePath })
      .containsExactly("Documents/renamed.pdf", "Documents/external.pdf", "Documents/renamed (1).pdf")

    repository.trashDocument(DocumentId("Documents/external.pdf"), nowEpochMillis = 1_000L)
    assertThat(repository.hasFreshScanSnapshot).isFalse()
    assertThat(repository.getScannedDocuments().map { it.id.relativePath })
      .containsExactly("Documents/renamed.pdf", "Documents/renamed (1).pdf")

    assertThat(repository.restoreDocument(DocumentId("Documents/external.pdf"))).isTrue()
    assertThat(repository.hasFreshScanSnapshot).isFalse()
    assertThat(repository.getScannedDocuments().map { it.id.relativePath })
      .containsExactly("Documents/renamed.pdf", "Documents/external.pdf", "Documents/renamed (1).pdf")

    // Non-default exclusion scan does not overwrite or invalidate the unfiltered snapshot.
    val filtered = repository.scanDocuments(excludedRelativeDirs = setOf("Documents"))
    assertThat(filtered).isEmpty()
    assertThat(repository.hasFreshScanSnapshot).isTrue()
    assertThat(repository.getScannedDocuments()).hasSize(3)
  }

  @Test
  fun getScannedDocuments_coalescesConcurrentCalls(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    repeat(25) { idx ->
      File(docsDir, "file_$idx.txt").writeText("data $idx")
    }
    val walkCount = java.util.concurrent.atomic.AtomicInteger(0)
    val firstWalkStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
    val releaseWalk = kotlinx.coroutines.CompletableDeferred<Unit>()
    val ioRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = kotlinx.coroutines.Dispatchers.IO,
      onBeforeWalk = {
        if (walkCount.incrementAndGet() == 1) {
          firstWalkStarted.complete(Unit)
          kotlinx.coroutines.runBlocking { releaseWalk.await() }
        }
      },
    )

    val (first, second) = kotlinx.coroutines.coroutineScope {
      val a = this.async { ioRepo.getScannedDocuments() }
      firstWalkStarted.await()
      val b = this.async { ioRepo.getScannedDocuments() }
      releaseWalk.complete(Unit)
      a.await() to b.await()
    }
    assertThat(walkCount.get()).isEqualTo(1)
    assertThat(first).hasSize(25)
    assertThat(second).isEqualTo(first)
    assertThat(ioRepo.hasFreshScanSnapshot).isTrue()
  }

  @Test
  fun scanDocuments_throwsAccessDeniedWhenStorageRootIsUnreadable(): Unit = runBlocking {
    val unreadableRoot = tempFolder.newFolder("unreadable_root")
    val restrictedRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = unreadableRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    val changed = unreadableRoot.setReadable(false, false)
    org.junit.Assume.assumeTrue("Filesystem did not clear read permission", changed && !unreadableRoot.canRead())
    try {
      var threw = false
      try {
        restrictedRepo.scanDocuments()
      } catch (_: java.nio.file.AccessDeniedException) {
        threw = true
      }
      assertThat(threw).isTrue()
    } finally {
      unreadableRoot.setReadable(true, true)
    }
  }

  @Test
  fun scanDocuments_skipsSymlinksPointingOutsideStorageRoot(): Unit = runBlocking {
    val outsideDir = tempFolder.newFolder("outside")
    val outsideFile = File(outsideDir, "secret.txt").apply { writeText("outside secret") }
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "inside.txt").writeText("inside ok")
    java.nio.file.Files.createSymbolicLink(File(docsDir, "link_file.txt").toPath(), outsideFile.toPath())
    java.nio.file.Files.createSymbolicLink(File(docsDir, "link_dir").toPath(), outsideDir.toPath())

    val scanned = repository.scanDocuments()
    assertThat(scanned.map { it.id.relativePath }).containsExactly("Documents/inside.txt")
  }

  @Test
  fun scanDocuments_ordersEqualTimestampFilesByRelativePath(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    for (name in listOf("z_file.txt", "a_file.txt", "m_file.txt")) {
      File(docsDir, name).apply {
        writeText(name)
        setLastModified(5_000L)
      }
    }
    File(docsDir, "newest.txt").apply {
      writeText("newest")
      setLastModified(9_000L)
    }

    val scanned = repository.scanDocuments()
    assertThat(scanned.map { it.id.relativePath }).containsExactly(
      "Documents/newest.txt",
      "Documents/a_file.txt",
      "Documents/m_file.txt",
      "Documents/z_file.txt",
    ).inOrder()
  }

  @Test
  fun getScannedDocuments_doesNotReturnPreMutationSnapshotWhenMutationInterleavesInFlightScan(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val first = File(docsDir, "first.pdf").apply { writeText("one") }
    val walkCount = java.util.concurrent.atomic.AtomicInteger(0)
    val firstWalkStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
    val releaseFirstWalk = kotlinx.coroutines.CompletableDeferred<Unit>()
    val ioRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.IO,
      onBeforeWalk = {
        if (walkCount.incrementAndGet() == 1) {
          firstWalkStarted.complete(Unit)
          releaseFirstWalk.await()
        }
      },
    )

    kotlinx.coroutines.coroutineScope {
      val caller1 = async { ioRepo.getScannedDocuments(forceRefresh = false) }
      firstWalkStarted.await()

      assertThat(ioRepo.renameFile(first, "renamed.pdf")).isNotNull()

      val caller2 = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        ioRepo.getScannedDocuments(forceRefresh = false)
      }
      kotlinx.coroutines.yield()
      releaseFirstWalk.complete(Unit)

      caller1.await()
      val caller2Docs = caller2.await()
      assertThat(caller2Docs.map { it.id.relativePath }).containsExactly("Documents/renamed.pdf")
      assertThat(ioRepo.hasFreshScanSnapshot).isTrue()
    }
  }

  @Test
  fun getScannedDocuments_mutationRightBeforeSnapshotCommitLeavesHasFreshFalseAndForcesRescan(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val first = File(docsDir, "first.pdf").apply { writeText("one") }
    val walkCount = java.util.concurrent.atomic.AtomicInteger(0)
    lateinit var ioRepo: DefaultFileStorageRepository
    ioRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.IO,
      onAfterWalk = {
        if (walkCount.incrementAndGet() == 1) {
          assertThat(ioRepo.renameFile(first, "renamed.pdf")).isNotNull()
        }
      },
    )

    ioRepo.getScannedDocuments(forceRefresh = false)
    assertThat(ioRepo.hasFreshScanSnapshot).isFalse()

    val rescanned = ioRepo.getScannedDocuments(forceRefresh = false)
    assertThat(rescanned.map { it.id.relativePath }).containsExactly("Documents/renamed.pdf")
    assertThat(ioRepo.hasFreshScanSnapshot).isTrue()
    assertThat(walkCount.get()).isEqualTo(2)
  }

  @Test
  fun emptyTrash_atomicallyDetachesTrashDirBeforeRecursiveDeletionAndIgnoresClockSkew(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val first = File(docsDir, "first.pdf").apply { writeText("one") }
    val second = File(docsDir, "future.pdf").apply { writeText("two") }
    val folder = File(storageRoot, "Archive").apply { mkdirs() }
    File(folder, "inside.txt").writeText("nested")

    val deleteStarted = CountDownLatch(1)
    val allowDelete = CountDownLatch(1)
    val quarantineRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.IO,
      directoryDeleter = { dir ->
        deleteStarted.countDown()
        check(allowDelete.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish purging dir" }
        dir.deleteRecursively()
      },
    )

    quarantineRepo.trashDocument(DocumentId("Documents/first.pdf"), nowEpochMillis = 1_000L)
    quarantineRepo.trashDocument(DocumentId("Documents/future.pdf"), nowEpochMillis = 9_999_999_999_999L)
    quarantineRepo.trashDocument(DocumentId("Archive"), nowEpochMillis = 2_000L)
    assertThat(quarantineRepo.listTrashedDocuments()).hasSize(3)
    assertThat(first.exists()).isFalse()
    assertThat(second.exists()).isFalse()

    val duringPurge = File(docsDir, "during_purge.txt").apply { writeText("keep me") }
    try {
      val purgeJob = async(Dispatchers.IO) { quarantineRepo.emptyTrash() }
      assertThat(deleteStarted.await(5, TimeUnit.SECONDS)).isTrue()

      assertThat(quarantineRepo.listTrashedDocuments()).isEmpty()
      val scannedPaths = quarantineRepo.scanDocuments().map { it.id.relativePath }
      assertThat(scannedPaths.any { ".purging-" in it }).isFalse()

      quarantineRepo.trashDocument(DocumentId("Documents/during_purge.txt"), nowEpochMillis = 5_000L)
      assertThat(quarantineRepo.listTrashedDocuments().map { it.id })
        .containsExactly(DocumentId("Documents/during_purge.txt"))

      allowDelete.countDown()
      assertThat(purgeJob.await()).isEqualTo(3)
    } finally {
      allowDelete.countDown()
    }

    val leftoverStaging = storageRoot.listFiles { file -> file.name.contains(".purging-") }.orEmpty()
    assertThat(leftoverStaging).isEmpty()
    assertThat(quarantineRepo.restoreDocument(DocumentId("Documents/during_purge.txt"))).isTrue()
    assertThat(duringPurge.readText()).isEqualTo("keep me")
  }

  @Test
  fun emptyTrash_andPurgeExpiredTrash_sweepCrashLeftoverPurgingDirectories(): Unit = runBlocking {
    trashDir.mkdirs()
    val staleOne = File(storageRoot, ".semantic_file_manager_trash.purging-stale1").apply { mkdirs() }
    File(staleOne, "leftover.bin").writeText("old1")
    assertThat(repository.emptyTrash()).isEqualTo(0)
    assertThat(staleOne.exists()).isFalse()

    val staleTwo = File(storageRoot, ".semantic_file_manager_trash.purging-stale2").apply { mkdirs() }
    File(staleTwo, "leftover.bin").writeText("old2")
    assertThat(repository.purgeExpiredTrash(nowEpochMillis = 10_000L, retentionMillis = 1_000L)).isEqualTo(0)
    assertThat(staleTwo.exists()).isFalse()
  }

  @Test
  fun emptyTrash_fallsBackToInPlaceDeletionWhenDirectoryRenameFails(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "single.txt").writeText("fallback")
    val noRenameRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
      fileRenamer = { _, _ -> false },
    )

    noRenameRepo.trashDocument(DocumentId("Documents/single.txt"), nowEpochMillis = 1_000L)
    assertThat(noRenameRepo.listTrashedDocuments()).hasSize(1)
    assertThat(noRenameRepo.emptyTrash()).isEqualTo(1)
    assertThat(noRenameRepo.listTrashedDocuments()).isEmpty()
  }

  @Test
  fun purgeExpiredTrash_stagesOnlyExpiredEntriesPreservesUnexpiredAndBlocksConcurrentSweep(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val expiredFile = File(docsDir, "expired.txt").apply { writeText("old") }
    val expiredFolder = File(storageRoot, "OldFolder").apply { mkdirs() }
    File(expiredFolder, "nested.txt").writeText("nested old")
    val freshFile = File(docsDir, "fresh.txt").apply { writeText("keep fresh") }

    val deleteCalls = java.util.concurrent.atomic.AtomicInteger(0)
    val deleteStarted = CountDownLatch(1)
    val allowDelete = CountDownLatch(1)
    val partialRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.IO,
      directoryDeleter = { dir ->
        deleteCalls.incrementAndGet()
        deleteStarted.countDown()
        check(allowDelete.await(5, TimeUnit.SECONDS)) { "Timed out waiting to delete partial staging dir" }
        dir.deleteRecursively()
      },
    )

    partialRepo.trashDocument(DocumentId("Documents/expired.txt"), nowEpochMillis = 1_000L)
    partialRepo.trashDocument(DocumentId("OldFolder"), nowEpochMillis = 2_000L)
    partialRepo.trashDocument(DocumentId("Documents/fresh.txt"), nowEpochMillis = 9_000L)
    assertThat(expiredFile.exists()).isFalse()
    assertThat(freshFile.exists()).isFalse()

    try {
      val purgeJob = async(Dispatchers.IO) {
        partialRepo.purgeExpiredTrash(nowEpochMillis = 10_000L, retentionMillis = 5_000L)
      }
      assertThat(deleteStarted.await(5, TimeUnit.SECONDS)).isTrue()

      assertThat(partialRepo.listTrashedDocuments().map { it.id })
        .containsExactly(DocumentId("Documents/fresh.txt"))
      assertThat(partialRepo.purgeExpiredTrash(nowEpochMillis = 10_000L, retentionMillis = 5_000L)).isEqualTo(0)
      assertThat(deleteCalls.get()).isEqualTo(1)
      val scannedPaths = partialRepo.scanDocuments().map { it.id.relativePath }
      assertThat(scannedPaths.any { ".purging-" in it }).isFalse()

      allowDelete.countDown()
      assertThat(purgeJob.await()).isEqualTo(2)
    } finally {
      allowDelete.countDown()
    }

    val leftoverStaging = storageRoot.listFiles { file -> file.name.contains(".purging-") }.orEmpty()
    assertThat(leftoverStaging).isEmpty()
    assertThat(partialRepo.listTrashedDocuments().map { it.id })
      .containsExactly(DocumentId("Documents/fresh.txt"))
    assertThat(partialRepo.restoreDocument(DocumentId("Documents/fresh.txt"))).isTrue()
    assertThat(freshFile.readText()).isEqualTo("keep fresh")
  }

  @Test
  fun purgeExpiredTrash_partialStagingFallsBackPerEntryAndCleansEmptyStagingDir(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    val expiredOne = File(docsDir, "expired_1.txt").apply { writeText("old1") }
    val expiredTwo = File(docsDir, "expired_2.txt").apply { writeText("old2") }
    val fresh = File(docsDir, "fresh.txt").apply { writeText("keep me") }

    val stagedBinRenames = java.util.concurrent.atomic.AtomicInteger(0)
    val mixedRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
      fileRenamer = { src, dst ->
        val isStagingPayload = dst.parentFile?.name?.contains(".purging-") == true && dst.name.endsWith(".bin")
        if (isStagingPayload && stagedBinRenames.getAndIncrement() >= 1) {
          false
        } else {
          src.renameTo(dst)
        }
      },
    )

    mixedRepo.trashDocument(DocumentId("Documents/expired_1.txt"), nowEpochMillis = 1_000L)
    mixedRepo.trashDocument(DocumentId("Documents/expired_2.txt"), nowEpochMillis = 2_000L)
    mixedRepo.trashDocument(DocumentId("Documents/fresh.txt"), nowEpochMillis = 9_000L)
    assertThat(mixedRepo.purgeExpiredTrash(nowEpochMillis = 10_000L, retentionMillis = 5_000L)).isEqualTo(2)
    assertThat(stagedBinRenames.get()).isEqualTo(2)
    assertThat(storageRoot.listFiles { file -> file.name.contains(".purging-") }.orEmpty()).isEmpty()
    assertThat(expiredOne.exists()).isFalse()
    assertThat(expiredTwo.exists()).isFalse()
    assertThat(mixedRepo.listTrashedDocuments().map { it.id })
      .containsExactly(DocumentId("Documents/fresh.txt"))
    assertThat(mixedRepo.restoreDocument(DocumentId("Documents/fresh.txt"))).isTrue()
    assertThat(fresh.readText()).isEqualTo("keep me")

    val allFallbackExpired = File(docsDir, "expired_only.txt").apply { writeText("old only") }
    val allFallbackRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.Unconfined,
      fileRenamer = { src, dst ->
        if (dst.parentFile?.name?.contains(".purging-") == true) false else src.renameTo(dst)
      },
    )

    allFallbackRepo.trashDocument(DocumentId("Documents/expired_only.txt"), nowEpochMillis = 1_000L)
    allFallbackRepo.trashDocument(DocumentId("Documents/fresh.txt"), nowEpochMillis = 9_000L)
    assertThat(allFallbackRepo.purgeExpiredTrash(nowEpochMillis = 10_000L, retentionMillis = 5_000L)).isEqualTo(1)
    assertThat(storageRoot.listFiles { file -> file.name.contains(".purging-") }.orEmpty()).isEmpty()
    assertThat(allFallbackExpired.exists()).isFalse()
    assertThat(allFallbackRepo.listTrashedDocuments().map { it.id })
      .containsExactly(DocumentId("Documents/fresh.txt"))
    assertThat(allFallbackRepo.restoreDocument(DocumentId("Documents/fresh.txt"))).isTrue()
    assertThat(fresh.readText()).isEqualTo("keep me")
  }

  @Test
  fun sweepStalePurgingDirectories_claimsCandidatesExclusivelyAcrossConcurrentSweeps(): Unit = runBlocking {
    trashDir.mkdirs()
    val staleDir = File(storageRoot, ".semantic_file_manager_trash.purging-stale-race").apply { mkdirs() }
    File(staleDir, "leftover.bin").writeText("stale")

    val deleteCalls = java.util.concurrent.atomic.AtomicInteger(0)
    val deleteStarted = CountDownLatch(1)
    val allowDelete = CountDownLatch(1)
    val raceRepo = DefaultFileStorageRepository(
      rootProvider = object : StorageRootProvider {
        override val externalStorageRoot: File = storageRoot
        override val trashDirectory: File = trashDir
      },
      fileHasher = FileHasher(),
      imageFingerprinter = object : ImageFingerprinter {
        override fun fingerprint(file: File): ImageFingerprint? = null
      },
      ioContext = Dispatchers.IO,
      directoryDeleter = { dir ->
        deleteCalls.incrementAndGet()
        deleteStarted.countDown()
        check(allowDelete.await(5, TimeUnit.SECONDS)) { "Timed out waiting for stale dir sweep" }
        dir.deleteRecursively()
      },
    )

    try {
      val firstSweep = async(Dispatchers.IO) { raceRepo.emptyTrash() }
      assertThat(deleteStarted.await(5, TimeUnit.SECONDS)).isTrue()

      assertThat(raceRepo.emptyTrash()).isEqualTo(0)
      assertThat(deleteCalls.get()).isEqualTo(1)

      allowDelete.countDown()
      assertThat(firstSweep.await()).isEqualTo(0)
    } finally {
      allowDelete.countDown()
    }

    assertThat(deleteCalls.get()).isEqualTo(1)
    assertThat(staleDir.exists()).isFalse()
  }
}
