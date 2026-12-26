package dev.bongballe.data.files

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.ScanRoot
import java.io.File
import kotlinx.coroutines.Dispatchers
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
  fun scanDocuments_skipsHiddenDirectoriesAndUnsupportedFiles(): Unit = runBlocking {
    val docsDir = File(storageRoot, "Documents").apply { mkdirs() }
    File(docsDir, "lease.pdf").writeText("pdf bytes")
    File(docsDir, ".hidden.pdf").writeText("hidden file")
    File(docsDir, ".thumbnails").apply { mkdirs() }.let { dir ->
      File(dir, "thumb.png").writeText("ignored thumbnail")
    }
    File(docsDir, "archive.zip").writeText("ignored zip")

    val scanned = repository.scanDocuments(setOf(ScanRoot.DOCUMENTS))
    assertThat(scanned.map { it.id.relativePath }).containsExactly("Documents/lease.pdf")
  }

  @Test
  fun resolveFile_rejectsPathTraversal() {
    assertThrows(IllegalArgumentException::class.java) {
      repository.resolveFile(DocumentId("Documents/../../etc/passwd"))
    }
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
  fun trashRestoreAndPurge_handlesDuplicatePathsAndCorruptMetaIsolation(): Unit = runBlocking {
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

    // Inject a corrupt .meta file to verify isolation.
    File(trashDir, "corrupt.meta").writeText("relativePath=\ntrashedAt=not_a_number\n")

    val trashed = repository.listTrashedDocuments()
    assertThat(trashed).hasSize(2)
    assertThat(trashed[0].trashedAtEpochMillis).isEqualTo(2_000L)

    // Restoring recovers the latest version.
    assertThat(repository.restoreDocument(docId)).isTrue()
    assertThat(target.readText()).isEqualTo("second version")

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
}
