package dev.bongballe.data.files

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.ScanRoot
import java.io.File
import java.util.concurrent.TimeUnit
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
    storageRoot = tempFolder.newFolder("storage")
    trashDir = tempFolder.newFolder("trash")
    val rootProvider = object : StorageRootProvider {
      override val externalStorageRoot: File = storageRoot
      override val trashDirectory: File = trashDir
    }
    val fakeFingerprinter = object : ImageFingerprinter {
      override fun fingerprint(file: File): ImageFingerprint =
        ImageFingerprint(dHash = file.name.hashCode().toLong(), widthPx = 1080, heightPx = 1440)
    }
    repository = DefaultFileStorageRepository(
      rootProvider = rootProvider,
      fileHasher = FileHasher(),
      imageFingerprinter = fakeFingerprinter,
      ioContext = Dispatchers.Unconfined,
    )
  }

  @Test
  fun scanDocuments_discoversSupportedTypesAcrossRootsAndIgnoresHiddenAndUnsupported(): Unit = runBlocking {
    writeStorageFile("Documents/lease-2026.pdf", "pdf-bytes")
    writeStorageFile("Download/notes.md", "# notes")
    writeStorageFile("Pictures/Screenshots/receipt.png", "png-bytes")
    writeStorageFile("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/policy.docx", "docx")
    writeStorageFile("Documents/.hidden.pdf", "skip")
    writeStorageFile("Download/video.mp4", "skip")

    val docs = repository.scanDocuments()

    assertThat(docs.map { it.id.relativePath }).containsExactly(
      "Documents/lease-2026.pdf",
      "Download/notes.md",
      "Pictures/Screenshots/receipt.png",
      "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/policy.docx",
    )
    val byId = docs.associateBy { it.id.relativePath }
    assertThat(byId.getValue("Documents/lease-2026.pdf").type).isEqualTo(DocumentType.PDF)
    assertThat(byId.getValue("Documents/lease-2026.pdf").scanRoot).isEqualTo(ScanRoot.DOCUMENTS)
    assertThat(byId.getValue("Pictures/Screenshots/receipt.png").type).isEqualTo(DocumentType.IMAGE)
    assertThat(byId.getValue("Pictures/Screenshots/receipt.png").scanRoot).isEqualTo(ScanRoot.SCREENSHOTS)
    assertThat(byId.getValue("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/policy.docx").scanRoot)
      .isEqualTo(ScanRoot.WHATSAPP_DOCUMENTS)
  }

  @Test
  fun resolveFile_rejectsPathTraversalOutsideStorageRoot() {
    assertThrows(IllegalArgumentException::class.java) {
      repository.resolveFile(DocumentId("Documents/../../etc/passwd"))
    }
  }

  @Test
  fun computeSha256_producesMatchingHexForIdenticalContentsAndDiffersForModified(): Unit = runBlocking {
    writeStorageFile("Documents/a.txt", "identical content")
    writeStorageFile("Download/b.txt", "identical content")
    writeStorageFile("Download/c.txt", "different content")

    val hashA = repository.computeSha256(DocumentId("Documents/a.txt"))
    val hashB = repository.computeSha256(DocumentId("Download/b.txt"))
    val hashC = repository.computeSha256(DocumentId("Download/c.txt"))

    assertThat(hashA).hasLength(64)
    assertThat(hashA).isEqualTo(hashB)
    assertThat(hashA).isNotEqualTo(hashC)
  }

  @Test
  fun trashAndRestore_movesFileOutOfStorageAndRestoresContentIntact(): Unit = runBlocking {
    val file = writeStorageFile("Documents/lease.pdf", "important-lease-content")
    val id = DocumentId("Documents/lease.pdf")

    val trashed = repository.trashDocument(id, nowEpochMillis = 1_000L)

    assertThat(file.exists()).isFalse()
    assertThat(trashed.id).isEqualTo(id)
    assertThat(trashed.sizeBytes).isEqualTo("important-lease-content".length.toLong())
    assertThat(repository.listTrashedDocuments()).containsExactly(trashed)

    val restored = repository.restoreDocument(id)
    assertThat(restored).isTrue()
    assertThat(file.exists()).isTrue()
    assertThat(file.readText()).isEqualTo("important-lease-content")
    assertThat(repository.listTrashedDocuments()).isEmpty()
  }

  @Test
  fun purgeExpiredTrash_removesOnlyEntriesPastRetentionWindow(): Unit = runBlocking {
    writeStorageFile("Documents/old.pdf", "old")
    writeStorageFile("Documents/recent.pdf", "recent")

    val dayMs = TimeUnit.DAYS.toMillis(1)
    repository.trashDocument(DocumentId("Documents/old.pdf"), nowEpochMillis = 0L)
    repository.trashDocument(DocumentId("Documents/recent.pdf"), nowEpochMillis = 25L * dayMs)

    val purged = repository.purgeExpiredTrash(
      nowEpochMillis = 35L * dayMs,
      retentionMillis = 30L * dayMs,
    )

    assertThat(purged).isEqualTo(1)
    assertThat(repository.listTrashedDocuments().map { it.id })
      .containsExactly(DocumentId("Documents/recent.pdf"))
  }

  @Test
  fun renameMoveAndCopy_handleCollisionsWithoutOverwriting(): Unit = runBlocking {
    val file = writeStorageFile("Documents/report.txt", "v1")
    val targetDir = File(storageRoot, "Download").apply { mkdirs() }
    File(targetDir, "report.txt").writeText("existing")

    val copied = repository.copyFile(file, targetDir)
    assertThat(copied?.name).isEqualTo("report (1).txt")
    assertThat(copied?.readText()).isEqualTo("v1")
    assertThat(File(targetDir, "report.txt").readText()).isEqualTo("existing")

    val renamed = repository.renameFile(file, "report-final.txt")
    assertThat(renamed?.name).isEqualTo("report-final.txt")
    assertThat(file.exists()).isFalse()

    val moved = repository.moveFile(requireNotNull(renamed), targetDir)
    assertThat(moved?.parentFile).isEqualTo(targetDir)
    assertThat(moved?.readText()).isEqualTo("v1")
  }

  @Test
  fun dHashCalculator_givesZeroDistanceForUniformlyScaledBrightnessAndSmallDistanceForMinorNoise() {
    val base = IntArray(DHashCalculator.GRID_SIZE) { i ->
      val col = i % DHashCalculator.GRID_WIDTH
      val row = i / DHashCalculator.GRID_WIDTH
      (col * 25 + row * 5) % 255
    }
    // Brightness shift preserves horizontal gradients -> identical dHash.
    val brighter = IntArray(DHashCalculator.GRID_SIZE) { i -> (base[i] + 15).coerceAtMost(255) }
    // Flip a single cell gradient -> tiny Hamming distance.
    val noisy = base.copyOf().apply { this[0] = 250 }
    // Inverted gradient -> large Hamming distance.
    val inverted = IntArray(DHashCalculator.GRID_SIZE) { i -> 255 - base[i] }

    val baseHash = DHashCalculator.computeDHash(base)
    assertThat(DHashCalculator.hammingDistance(baseHash, DHashCalculator.computeDHash(brighter))).isEqualTo(0)
    assertThat(DHashCalculator.hammingDistance(baseHash, DHashCalculator.computeDHash(noisy))).isAtMost(2)
    assertThat(DHashCalculator.hammingDistance(baseHash, DHashCalculator.computeDHash(inverted))).isGreaterThan(30)
  }

  private fun writeStorageFile(relativePath: String, content: String): File {
    val file = File(storageRoot, relativePath)
    file.parentFile?.mkdirs()
    file.writeText(content)
    return file
  }
}
