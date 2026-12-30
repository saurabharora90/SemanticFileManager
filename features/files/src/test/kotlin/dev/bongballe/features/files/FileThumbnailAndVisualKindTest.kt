package dev.bongballe.features.files

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentType
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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
  fun resolve_mapsExtensionsToSpecializedVisualKindsAndLabels() {
    assertThat(FileVisualKind.resolve("report.pdf")).isEqualTo(FileVisualKind.PDF)
    assertThat(FileVisualKind.resolve("photo.JPG")).isEqualTo(FileVisualKind.IMAGE)
    assertThat(FileVisualKind.resolve("contract.docx")).isEqualTo(FileVisualKind.DOCX)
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

    assertThat(FileVisualKind.AUDIO.detailsLabel).isEqualTo("Audio")
    assertThat(FileVisualKind.VIDEO.detailsLabel).isEqualTo("Video")
    assertThat(FileVisualKind.HTML.detailsLabel).isEqualTo("HTML")
    assertThat(FileVisualKind.ARCHIVE.detailsLabel).isEqualTo("Archive")
    assertThat(FileVisualKind.AUDIO.supportsThumbnailPreview).isFalse()
    assertThat(FileVisualKind.ARCHIVE.supportsThumbnailPreview).isFalse()
    assertThat(FileVisualKind.PDF.supportsThumbnailPreview).isTrue()
    assertThat(FileVisualKind.VIDEO.supportsThumbnailPreview).isTrue()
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
}
