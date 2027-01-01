package dev.bongballe.libs.design

import coil3.disk.directory
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentType
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileThumbnailAndVisualKindTest {

  private lateinit var tempDir: File

  @Before
  fun setUp() {
    tempDir = Files.createTempDirectory("sfm_thumb_test").toFile()
  }

  @After
  fun tearDown() {
    tempDir.deleteRecursively()
  }

  @Test
  fun resolve_mapsExtensionsAndDocumentTypeFallbacks() {
    assertThat(FileVisualKind.resolve("report.pdf")).isEqualTo(FileVisualKind.PDF)
    assertThat(FileVisualKind.resolve("photo.JPG")).isEqualTo(FileVisualKind.IMAGE)
    assertThat(FileVisualKind.resolve("contract.docx")).isEqualTo(FileVisualKind.DOCX)
    assertThat(FileVisualKind.DOCX.supportsThumbnailPreview).isTrue()
    assertThat(FileVisualKind.resolve("legacy.doc")).isEqualTo(FileVisualKind.DOCUMENT)
    assertThat(FileVisualKind.resolve("draft.odt")).isEqualTo(FileVisualKind.DOCUMENT)
    assertThat(FileVisualKind.resolve("notes.rtf")).isEqualTo(FileVisualKind.DOCUMENT)
    assertThat(FileVisualKind.resolve("noext", DocumentType.DOCX)).isEqualTo(FileVisualKind.DOCUMENT)
    assertThat(FileVisualKind.DOCUMENT.supportsThumbnailPreview).isFalse()
    assertThat(FileVisualKind.DOCUMENT.isDocumentPaperPreview).isFalse()
    assertThat(FileVisualKind.resolve("index.html")).isEqualTo(FileVisualKind.HTML)
    assertThat(FileVisualKind.resolve("page.HTM")).isEqualTo(FileVisualKind.HTML)
    assertThat(FileVisualKind.resolve("notes.txt")).isEqualTo(FileVisualKind.TEXT)
    assertThat(FileVisualKind.resolve("README.md")).isEqualTo(FileVisualKind.TEXT)
    assertThat(FileVisualKind.resolve("song.mp3")).isEqualTo(FileVisualKind.AUDIO)
    assertThat(FileVisualKind.resolve("track.flac")).isEqualTo(FileVisualKind.AUDIO)
    assertThat(FileVisualKind.resolve("clip.mp4")).isEqualTo(FileVisualKind.VIDEO)
    assertThat(FileVisualKind.resolve("movie.mkv")).isEqualTo(FileVisualKind.VIDEO)
    assertThat(FileVisualKind.resolve("backup.zip")).isEqualTo(FileVisualKind.ARCHIVE)
    assertThat(FileVisualKind.resolve("unknown.bin")).isEqualTo(FileVisualKind.OTHER)
    assertThat(FileVisualKind.resolve("noext", DocumentType.PDF)).isEqualTo(FileVisualKind.PDF)
    assertThat(FileVisualKind.resolve("noext", DocumentType.MARKDOWN)).isEqualTo(FileVisualKind.TEXT)
    assertThat(FileVisualKind.isInlineImage("photo.JPG")).isTrue()
    assertThat(FileVisualKind.isInlineImage("diagram.webp")).isTrue()
    assertThat(FileVisualKind.isInlineImage("scan.heic")).isTrue()
    assertThat(FileVisualKind.isInlineImage("anim.gif")).isTrue()
    assertThat(FileVisualKind.isInlineImage("noext", DocumentType.IMAGE)).isTrue()
    assertThat(FileVisualKind.isInlineImage("vector.svg")).isFalse()
    assertThat(FileVisualKind.isInlineImage("sensor.raw")).isFalse()
    assertThat(FileVisualKind.isInlineImage("report.pdf", DocumentType.PDF)).isFalse()
    assertThat(FileVisualKind.isInlineImage("clip.mp4")).isFalse()
  }

  @Test
  fun stripHtmlToPreviewText_removesScriptsStylesAndTagsAndDecodesEntities() {
    val html = """
      <html>
        <head>
          <title>Quarterly &amp; Annual Summary</title>
          <style>body { color: red; }</style>
          <script>alert("ignore me");</script>
        </head>
        <body>
          <h1>Revenue &gt; Forecast</h1>
          <p>First&nbsp;paragraph &quot;quoted&quot; &#39;text&#39;.</p>
        </body>
      </html>
    """.trimIndent()

    val preview = FilePreviewRenderer.stripHtmlToPreviewText(html)
    assertThat(preview).contains("Quarterly & Annual Summary")
    assertThat(preview).contains("Revenue > Forecast")
    assertThat(preview).contains("First paragraph \"quoted\" 'text'.")
    assertThat(preview).doesNotContain("color: red")
    assertThat(preview).doesNotContain("alert(")
    assertThat(preview).doesNotContain("<p>")
  }

  @Test
  fun renderers_generateBitmapsForDocxHtmlAndTextAndNullForEmptyOrCorrupt() {
    val docxFile = File(tempDir, "lease.docx")
    ZipOutputStream(docxFile.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("word/document.xml"))
      zip.write(
        """
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:body>
            <w:p><w:r><w:t>Residential Lease Agreement</w:t></w:r></w:p>
            <w:p><w:r><w:t>Monthly rent is due on the first.</w:t></w:r></w:p>
          </w:body>
        </w:document>
        """.trimIndent().toByteArray(Charsets.UTF_8),
      )
      zip.closeEntry()
    }
    assertThat(FilePreviewRenderer.extractDocxSnippet(docxFile)).contains("Residential Lease Agreement")
    assertThat(FilePreviewRenderer.renderDocxThumbnail(docxFile, 160)).isNotNull()

    val htmlFile = File(tempDir, "summary.html").apply {
      writeText("<html><body><h1>Trip Plan</h1><p>Flight departs 08:30</p></body></html>")
    }
    assertThat(FilePreviewRenderer.renderHtmlThumbnail(htmlFile, 160)).isNotNull()

    val txtFile = File(tempDir, "notes.txt").apply {
      writeText("Meeting Notes\nReview Q1 budget and staffing plan.")
    }
    assertThat(FilePreviewRenderer.renderTextThumbnail(txtFile, 160)).isNotNull()

    val emptyTxt = File(tempDir, "empty.txt").apply { writeText("   \n  ") }
    assertThat(FilePreviewRenderer.renderTextThumbnail(emptyTxt, 160)).isNull()

    val missingPdf = File(tempDir, "missing.pdf")
    assertThat(FilePreviewRenderer.renderPdfThumbnail(missingPdf, 160)).isNull()

    val corruptDocx = File(tempDir, "corrupt.docx").apply { writeText("not a zip") }
    assertThat(FilePreviewRenderer.renderDocxThumbnail(corruptDocx, 160)).isNull()
  }

  @Test
  fun filePreviewRequest_cacheKeyIncludesModifiedTimeSizeAndSizeTier() {
    val file = File(tempDir, "report.pdf")
    val base = FilePreviewRequest(
      file = file,
      kind = FileVisualKind.PDF,
      lastModifiedEpochMillis = 1_000L,
      sizeBytes = 512L,
    )
    val modified = base.copy(lastModifiedEpochMillis = 2_000L)
    val resized = base.copy(sizeBytes = 1_024L)
    val gridTier = base.copy(sizeTier = "grid")

    assertThat(base.sizeTier).isEqualTo(FilePreviewRequest.DEFAULT_SIZE_TIER)
    assertThat(base.cacheKey()).isNotEqualTo(modified.cacheKey())
    assertThat(base.cacheKey()).isNotEqualTo(resized.cacheKey())
    assertThat(modified.cacheKey()).isNotEqualTo(resized.cacheKey())
    assertThat(base.cacheKey()).isNotEqualTo(gridTier.cacheKey())
  }

  @Test
  fun computePdfRenderSize_preservesAspectRatioAndBoundsExtremeSizes() {
    val portraitA4 = FilePreviewRenderer.computePdfRenderSize(pageWidth = 595, pageHeight = 842, targetMinSidePx = 300)
    assertThat(portraitA4.width).isEqualTo(300)
    assertThat(portraitA4.height).isEqualTo(425)

    val landscape = FilePreviewRenderer.computePdfRenderSize(pageWidth = 842, pageHeight = 595, targetMinSidePx = 300)
    assertThat(landscape.width).isEqualTo(425)
    assertThat(landscape.height).isEqualTo(300)

    val extremeTall = FilePreviewRenderer.computePdfRenderSize(
      pageWidth = 100,
      pageHeight = 1_000,
      targetMinSidePx = 300,
    )
    assertThat(extremeTall.height).isEqualTo(600)
    assertThat(extremeTall.width).isEqualTo(60)

    val cappedMax = FilePreviewRenderer.computePdfRenderSize(pageWidth = 200, pageHeight = 800, targetMinSidePx = 600)
    assertThat(cappedMax.height).isEqualTo(1_024)
    assertThat(cappedMax.width).isEqualTo(256)

    val zeroOrNegative = FilePreviewRenderer.computePdfRenderSize(pageWidth = 0, pageHeight = -5, targetMinSidePx = 256)
    assertThat(zeroOrNegative.width).isEqualTo(256)
    assertThat(zeroOrNegative.height).isEqualTo(256)
  }

  @Test
  fun renderImageThumbnail_downsamplesLargeImagesWithoutUpscalingSmallImages() {
    val largeFile = File(tempDir, "large.png")
    val largeBitmap = androidx.core.graphics.createBitmap(640, 320, android.graphics.Bitmap.Config.ARGB_8888)
    largeBitmap.eraseColor(android.graphics.Color.BLUE)
    largeFile.outputStream().use { out ->
      largeBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    }
    largeBitmap.recycle()

    val downsampled = FilePreviewRenderer.renderImageThumbnail(largeFile, 192)
    assertThat(downsampled).isNotNull()
    assertThat(downsampled!!.width).isEqualTo(192)
    assertThat(downsampled.height).isEqualTo(96)
    downsampled.recycle()

    val smallFile = File(tempDir, "small.png")
    val smallBitmap = androidx.core.graphics.createBitmap(64, 48, android.graphics.Bitmap.Config.ARGB_8888)
    smallBitmap.eraseColor(android.graphics.Color.GREEN)
    smallFile.outputStream().use { out ->
      smallBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    }
    smallBitmap.recycle()

    val kept = FilePreviewRenderer.renderImageThumbnail(smallFile, 192)
    assertThat(kept).isNotNull()
    assertThat(kept!!.width).isEqualTo(64)
    assertThat(kept.height).isEqualTo(48)
    kept.recycle()

    assertThat(FilePreviewRenderer.renderImageThumbnail(File(tempDir, "missing.png"), 192)).isNull()
    val corruptFile = File(tempDir, "corrupt.png").apply { writeText("not an image") }
    assertThat(FilePreviewRenderer.renderImageThumbnail(corruptFile, 192)).isNull()
  }

  @Test
  fun fileThumbnailFetcher_writesDiskCacheServesAfterSourceDeleteAndRespectsKeyChanges(): Unit =
    kotlinx.coroutines.runBlocking {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val cacheDir = File(tempDir, "disk_cache")
      val diskCache = coil3.disk.DiskCache.Builder()
        .directory(cacheDir)
        .maxSizeBytes(10L * 1024L * 1024L)
        .cleanupCoroutineContext(kotlinx.coroutines.Dispatchers.IO)
        .build()
      try {
        val textFile = File(tempDir, "note.txt").apply {
          writeText("Invoice Summary\nAmount due today: 120.00")
        }
        val request = FilePreviewRequest(
          file = textFile,
          kind = FileVisualKind.TEXT,
          lastModifiedEpochMillis = 1_000L,
          sizeBytes = textFile.length(),
        )
        val options = coil3.request.Options(
          context = context,
          size = coil3.size.Size(coil3.size.Dimension(120), coil3.size.Dimension(120)),
        )
        val fetcher = FileThumbnailFetcher(
          request = request,
          options = options,
          renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
          diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
          diskCache = diskCache,
        )

        val firstResult = fetcher.fetch()
        assertThat(firstResult).isInstanceOf(coil3.fetch.ImageFetchResult::class.java)

        // Delete the source file; a subsequent fetch must hit the persisted DiskCache entry.
        assertThat(textFile.delete()).isTrue()
        val cachedResult = fetcher.fetch()
        assertThat(cachedResult).isInstanceOf(coil3.fetch.SourceFetchResult::class.java)
        (cachedResult as coil3.fetch.SourceFetchResult).source.close()

        // Changing modified time or size misses the old disk cache entry.
        val modifiedFetcher = FileThumbnailFetcher(
          request = request.copy(lastModifiedEpochMillis = 2_000L),
          options = options,
          renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
          diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
          diskCache = diskCache,
        )
        assertThat(modifiedFetcher.fetch()).isNull()
      } finally {
        diskCache.shutdown()
      }
    }

  @Test
  fun factory_boundsVideoToTwoAndPdfToOneConcurrentRender(): Unit =
    kotlinx.coroutines.runBlocking {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val imageLoader = coil3.ImageLoader.Builder(context).build()
      try {
        val factory = FileThumbnailFetcher.Factory(kotlinx.coroutines.Dispatchers.IO)
        val options = coil3.request.Options(context = context)

        assertBoundedConcurrency(
          renderContext = (
            factory.create(
              FilePreviewRequest(
                file = File(tempDir, "video.mp4"),
                kind = FileVisualKind.VIDEO,
                lastModifiedEpochMillis = 1_000L,
                sizeBytes = 100L,
              ),
              options,
              imageLoader,
            ) as FileThumbnailFetcher
            ).renderContext,
          limit = 2,
        )

        assertBoundedConcurrency(
          renderContext = (
            factory.create(
              FilePreviewRequest(
                file = File(tempDir, "doc.pdf"),
                kind = FileVisualKind.PDF,
                lastModifiedEpochMillis = 1_000L,
                sizeBytes = 100L,
              ),
              options,
              imageLoader,
            ) as FileThumbnailFetcher
            ).renderContext,
          limit = 1,
        )
      } finally {
        imageLoader.shutdown()
      }
    }

  private suspend fun assertBoundedConcurrency(
    renderContext: kotlin.coroutines.CoroutineContext,
    limit: Int,
  ) = kotlinx.coroutines.coroutineScope {
    val entered = java.util.concurrent.CountDownLatch(limit)
    val overflow = java.util.concurrent.CountDownLatch(1)
    val release = java.util.concurrent.CountDownLatch(1)
    val active = java.util.concurrent.atomic.AtomicInteger(0)
    val peak = java.util.concurrent.atomic.AtomicInteger(0)
    val jobs = (1..(limit + 1)).map {
      launch(renderContext) {
        val current = active.incrementAndGet()
        peak.accumulateAndGet(current, ::maxOf)
        if (current > limit) {
          overflow.countDown()
        }
        entered.countDown()
        try {
          release.await(5L, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
          active.decrementAndGet()
        }
      }
    }
    try {
      assertThat(entered.await(5L, java.util.concurrent.TimeUnit.SECONDS)).isTrue()
      assertThat(overflow.await(100L, java.util.concurrent.TimeUnit.MILLISECONDS)).isFalse()
      assertThat(peak.get()).isEqualTo(limit)
    } finally {
      release.countDown()
      jobs.forEach { it.join() }
    }
  }

  @Test
  fun filePreviewKeyer_appendsSnappedTargetSizePx() {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    val request = FilePreviewRequest(
      file = File(tempDir, "report.pdf"),
      kind = FileVisualKind.PDF,
      lastModifiedEpochMillis = 1_000L,
      sizeBytes = 512L,
    )
    val keyer = FilePreviewKeyer()
    val compactKey = keyer.key(
      request,
      coil3.request.Options(
        context = context,
        size = coil3.size.Size(coil3.size.Dimension(96), coil3.size.Dimension(96)),
      ),
    )
    val defaultKey = keyer.key(
      request,
      coil3.request.Options(
        context = context,
        size = coil3.size.Size(coil3.size.Dimension(200), coil3.size.Dimension(200)),
      ),
    )
    assertThat(compactKey).isEqualTo("${request.cacheKey()}:${FileThumbnailFetcher.COMPACT_THUMBNAIL_PX}")
    assertThat(defaultKey).isEqualTo("${request.cacheKey()}:${FileThumbnailFetcher.DEFAULT_THUMBNAIL_PX}")
    assertThat(compactKey).isNotEqualTo(defaultKey)
  }

  @Test
  fun fileThumbnailFetcher_negativeCacheSkipsRepeatedCorruptRenders(): Unit = kotlinx.coroutines.runBlocking {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    val docFile = File(tempDir, "corrupt_then_valid.docx").apply { writeText("not a zip") }
    val request = FilePreviewRequest(
      file = docFile,
      kind = FileVisualKind.DOCX,
      lastModifiedEpochMillis = 1_000L,
      sizeBytes = 123L,
    )
    val options = coil3.request.Options(
      context = context,
      size = coil3.size.Size(coil3.size.Dimension(120), coil3.size.Dimension(120)),
    )
    val failedKeys = android.util.LruCache<String, Boolean>(16)
    val cachedFetcher = FileThumbnailFetcher(
      request = request,
      options = options,
      renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
      diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
      failedKeysCache = failedKeys,
    )
    assertThat(cachedFetcher.fetch()).isNull()

    // Replace contents with valid DOCX while keeping request key metadata unchanged.
    ZipOutputStream(docFile.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("word/document.xml"))
      zip.write(
        """
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:body><w:p><w:r><w:t>Recovered document</w:t></w:r></w:p></w:body>
        </w:document>
        """.trimIndent().toByteArray(Charsets.UTF_8),
      )
      zip.closeEntry()
    }
    assertThat(cachedFetcher.fetch()).isNull()

    val uncachedFetcher = FileThumbnailFetcher(
      request = request,
      options = options,
      renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
      diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
      failedKeysCache = null,
    )
    assertThat(uncachedFetcher.fetch()).isInstanceOf(coil3.fetch.ImageFetchResult::class.java)
  }

  @Test
  fun fileThumbnailFetcher_honorsOptionsDiskCacheKey(): Unit = kotlinx.coroutines.runBlocking {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    val cacheDir = File(tempDir, "custom_key_disk_cache")
    val diskCache = coil3.disk.DiskCache.Builder()
      .directory(cacheDir)
      .maxSizeBytes(10L * 1024L * 1024L)
      .cleanupCoroutineContext(kotlinx.coroutines.Dispatchers.IO)
      .build()
    try {
      val textFile = File(tempDir, "custom_key_note.txt").apply {
        writeText("Lease Addendum\nEffective January 2027")
      }
      val request = FilePreviewRequest(
        file = textFile,
        kind = FileVisualKind.TEXT,
        lastModifiedEpochMillis = 1_000L,
        sizeBytes = textFile.length(),
      )
      val size = coil3.size.Size(coil3.size.Dimension(120), coil3.size.Dimension(120))
      val v1Options = coil3.request.Options(context = context, size = size, diskCacheKey = "custom:v1")
      val v1Fetcher = FileThumbnailFetcher(
        request = request,
        options = v1Options,
        renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
        diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
        diskCache = diskCache,
      )
      assertThat(v1Fetcher.fetch()).isInstanceOf(coil3.fetch.ImageFetchResult::class.java)

      assertThat(textFile.delete()).isTrue()
      val cachedV1 = v1Fetcher.fetch()
      assertThat(cachedV1).isInstanceOf(coil3.fetch.SourceFetchResult::class.java)
      (cachedV1 as coil3.fetch.SourceFetchResult).source.close()

      val v2Fetcher = FileThumbnailFetcher(
        request = request,
        options = coil3.request.Options(context = context, size = size, diskCacheKey = "custom:v2"),
        renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
        diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
        diskCache = diskCache,
      )
      assertThat(v2Fetcher.fetch()).isNull()
    } finally {
      diskCache.shutdown()
    }
  }

  @Test
  fun fileThumbnailFetcher_fallsBackToRenderWhenDiskCacheReadThrowsIoException(): Unit =
    kotlinx.coroutines.runBlocking {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val textFile = File(tempDir, "fallback_note.txt").apply {
        writeText("Receipt\nTotal paid: 42.50")
      }
      val failingCache = object : coil3.disk.DiskCache {
        override val size: Long = 0L
        override val maxSize: Long = 1024L
        override val directory: okio.Path = okio.Path.Companion.run { tempDir.absolutePath.toPath() }
        override val fileSystem: okio.FileSystem = okio.FileSystem.SYSTEM
        override fun openSnapshot(key: String): coil3.disk.DiskCache.Snapshot =
          throw java.io.IOException("corrupt journal")
        override fun openEditor(key: String): coil3.disk.DiskCache.Editor? = null
        override fun remove(key: String): Boolean = false
        override fun clear() = Unit
        override fun shutdown() = Unit
      }
      val fetcher = FileThumbnailFetcher(
        request = FilePreviewRequest(
          file = textFile,
          kind = FileVisualKind.TEXT,
          lastModifiedEpochMillis = 1_000L,
          sizeBytes = textFile.length(),
        ),
        options = coil3.request.Options(
          context = context,
          size = coil3.size.Size(coil3.size.Dimension(120), coil3.size.Dimension(120)),
        ),
        renderContext = kotlinx.coroutines.Dispatchers.Unconfined,
        diskIoContext = kotlinx.coroutines.Dispatchers.Unconfined,
        diskCache = failingCache,
      )

      val result = fetcher.fetch()
      assertThat(result).isInstanceOf(coil3.fetch.ImageFetchResult::class.java)
    }

  @Test
  fun resolveTargetSizePx_snapsToCompactDefaultAndMaxTiers() {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    fun resolve(size: coil3.size.Size): Int =
      FileThumbnailFetcher.resolveTargetSizePx(coil3.request.Options(context = context, size = size))

    assertThat(resolve(coil3.size.Size(coil3.size.Dimension(120), coil3.size.Dimension(120))))
      .isEqualTo(FileThumbnailFetcher.COMPACT_THUMBNAIL_PX)
    assertThat(resolve(coil3.size.Size(coil3.size.Dimension(160), coil3.size.Dimension(160))))
      .isEqualTo(FileThumbnailFetcher.COMPACT_THUMBNAIL_PX)
    assertThat(resolve(coil3.size.Size(coil3.size.Dimension(161), coil3.size.Dimension(120))))
      .isEqualTo(FileThumbnailFetcher.DEFAULT_THUMBNAIL_PX)
    assertThat(resolve(coil3.size.Size(coil3.size.Dimension(256), coil3.size.Dimension(256))))
      .isEqualTo(FileThumbnailFetcher.DEFAULT_THUMBNAIL_PX)
    assertThat(resolve(coil3.size.Size(coil3.size.Dimension(300), coil3.size.Dimension(120))))
      .isEqualTo(FileThumbnailFetcher.MAX_THUMBNAIL_PX)
    assertThat(resolve(coil3.size.Size.ORIGINAL))
      .isEqualTo(FileThumbnailFetcher.DEFAULT_THUMBNAIL_PX)
  }

  @Test
  fun factory_boundsAsyncDiskWritesWithDropOldestChannel(): Unit = kotlinx.coroutines.runBlocking {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    val inFlightCount = FileThumbnailFetcher.MAX_CONCURRENT_DISK_WRITES
    val capacity = FileThumbnailFetcher.DISK_WRITE_QUEUE_CAPACITY
    val droppedCount = 5
    val totalRequests = inFlightCount + capacity + droppedCount
    val expectedCompletedCount = inFlightCount + capacity

    val workersBlocked = java.util.concurrent.CountDownLatch(inFlightCount)
    val releaseWorkers = java.util.concurrent.CountDownLatch(1)
    val allCommitted = java.util.concurrent.CountDownLatch(expectedCompletedCount)
    val committedKeys = java.util.Collections.synchronizedList(mutableListOf<String>())
    val gate = java.util.concurrent.atomic.AtomicInteger(0)

    val blockingDiskCache = object : coil3.disk.DiskCache {
      override val size: Long = 0L
      override val maxSize: Long = 10L * 1024L * 1024L
      override val directory: okio.Path = okio.Path.Companion.run { tempDir.absolutePath.toPath() }
      override val fileSystem: okio.FileSystem = okio.FileSystem.SYSTEM
      override fun openSnapshot(key: String): coil3.disk.DiskCache.Snapshot? = null
      override fun openEditor(key: String): coil3.disk.DiskCache.Editor {
        if (gate.incrementAndGet() <= inFlightCount) {
          workersBlocked.countDown()
          check(releaseWorkers.await(5L, java.util.concurrent.TimeUnit.SECONDS)) {
            "Timed out waiting to release blocked disk-write workers"
          }
        }
        val dataFile = File(tempDir, "entry_${key.hashCode()}.bin")
        val metadataFile = File(tempDir, "meta_${key.hashCode()}.bin")
        return object : coil3.disk.DiskCache.Editor {
          override val data: okio.Path = okio.Path.Companion.run { dataFile.absolutePath.toPath() }
          override val metadata: okio.Path = okio.Path.Companion.run { metadataFile.absolutePath.toPath() }
          override fun commit() {
            committedKeys.add(key)
            allCommitted.countDown()
          }
          override fun commitAndOpenSnapshot(): coil3.disk.DiskCache.Snapshot? {
            commit()
            return null
          }
          override fun abort() = Unit
        }
      }
      override fun remove(key: String): Boolean = false
      override fun clear() = Unit
      override fun shutdown() = Unit
    }

    val writeScope = kotlinx.coroutines.CoroutineScope(
      kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )
    val imageLoader = coil3.ImageLoader.Builder(context)
      .diskCache(blockingDiskCache)
      .build()
    try {
      val factory = FileThumbnailFetcher.Factory(
        ioDispatcher = kotlinx.coroutines.Dispatchers.IO,
        diskWriteScope = writeScope,
      )
      val sourceFile = File(tempDir, "queued.txt").apply {
        writeText("Title\nBody text for thumbnail preview.")
      }
      val size = coil3.size.Size(coil3.size.Dimension(120), coil3.size.Dimension(120))
      val request = FilePreviewRequest(
        file = sourceFile,
        kind = FileVisualKind.TEXT,
        lastModifiedEpochMillis = 1_000L,
        sizeBytes = sourceFile.length(),
      )

      suspend fun fetchKey(index: Int) {
        val options = coil3.request.Options(
          context = context,
          size = size,
          diskCacheKey = "k$index",
        )
        val fetcher = checkNotNull(factory.create(request, options, imageLoader))
        assertThat(fetcher.fetch()).isInstanceOf(coil3.fetch.ImageFetchResult::class.java)
      }

      // Fill and block both disk-write workers before overflowing the channel.
      for (i in 0 until inFlightCount) {
        fetchKey(i)
      }
      assertThat(workersBlocked.await(5L, java.util.concurrent.TimeUnit.SECONDS)).isTrue()

      for (i in inFlightCount until totalRequests) {
        fetchKey(i)
      }

      releaseWorkers.countDown()
      assertThat(allCommitted.await(5L, java.util.concurrent.TimeUnit.SECONDS)).isTrue()
      // Give any unexpected extra item a brief moment to run if it were not dropped.
      kotlinx.coroutines.delay(100L)

      val expectedKeys = (0 until inFlightCount).map { "k$it:${FileThumbnailFetcher.COMPACT_THUMBNAIL_PX}" } +
        (inFlightCount + droppedCount until totalRequests).map {
          "k$it:${FileThumbnailFetcher.COMPACT_THUMBNAIL_PX}"
        }
      assertThat(committedKeys).containsExactlyElementsIn(expectedKeys)
    } finally {
      releaseWorkers.countDown()
      writeScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
      imageLoader.shutdown()
    }
  }
}
