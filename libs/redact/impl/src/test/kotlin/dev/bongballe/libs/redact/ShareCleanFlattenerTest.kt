package dev.bongballe.libs.redact

import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.exifinterface.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.NormalizedRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareCleanFlattenerTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val flattener = DefaultShareCleanFlattener(Dispatchers.Unconfined)

  @Test
  fun flattenBitmap_paintsSolidBlackOverRedactedRegionAndPreservesRest() {
    val source = createBitmap(100, 100).apply { eraseColor(Color.WHITE) }
    val region = NormalizedRect(left = 0.2f, top = 0.2f, right = 0.6f, bottom = 0.6f)

    val flattened = flattener.flattenBitmap(source, listOf(region))
    try {
      // Inside redacted box -> opaque black.
      assertThat(flattened[40, 40]).isEqualTo(Color.BLACK)
      // Outside redacted box -> untouched white.
      assertThat(flattened[5, 5]).isEqualTo(Color.WHITE)
      assertThat(flattened[90, 90]).isEqualTo(Color.WHITE)
    } finally {
      flattened.recycle()
      source.recycle()
    }
  }

  @Test
  fun exportCleanPng_writesMetadataFreePng(): Unit = runBlocking {
    val source = createBitmap(64, 64).apply { eraseColor(Color.WHITE) }
    val outFile = tempFolder.newFile("clean.png")
    try {
      flattener.exportCleanPng(
        source = source,
        regions = listOf(NormalizedRect(0f, 0f, 0.5f, 0.5f)),
        outputFile = outFile,
        watermark = WatermarkConfig("FOR LANDLORD ONLY"),
      )
      assertThat(outFile.length()).isGreaterThan(0L)
      val exif = ExifInterface(outFile)
      assertThat(exif.getAttribute(ExifInterface.TAG_MAKE)).isNull()
      assertThat(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)).isNull()
    } finally {
      source.recycle()
    }
  }

  @Test
  fun computePdfPagePoints_scalesHighDpiBitmapsToA4LongEdge() {
    // High-DPI portrait page scales down to <= 842 pt long edge preserving aspect ratio.
    val (w, h) = DefaultShareCleanFlattener.computePdfPagePoints(1654, 2339)
    assertThat(h).isEqualTo(842)
    assertThat(w).isEqualTo(595)

    // Invalid dimensions fall back to ISO A4 points (595x842).
    assertThat(DefaultShareCleanFlattener.computePdfPagePoints(0, 0)).isEqualTo(595 to 842)

    // Small bitmap keeps original dimensions.
    assertThat(DefaultShareCleanFlattener.computePdfPagePoints(400, 500)).isEqualTo(400 to 500)
  }

  @Test
  fun exportCleanPdf_streamsPagesWritesNonEmptyPdfAndRejectsInvalidPageCount(): Unit = runBlocking {
    val outFile = tempFolder.newFile("clean.pdf")
    val renderedPages = mutableListOf<Int>()
    val writtenPages = mutableListOf<Triple<Int, Int, Int>>()
    var page1RedactedPixel: Int? = null
    val fakeFlattener = DefaultShareCleanFlattener(Dispatchers.Unconfined) {
      object : PdfDocumentWriter {
        override fun addPage(pageNumber: Int, widthPt: Int, heightPt: Int, bitmap: android.graphics.Bitmap) {
          writtenPages.add(Triple(pageNumber, widthPt, heightPt))
          if (pageNumber == 1) {
            page1RedactedPixel = bitmap[24, 30]
          }
        }

        override fun writeTo(outputFile: java.io.File) {
          outputFile.writeText("%PDF-1.4\n%fake-pages=${writtenPages.size}\n%%EOF")
        }

        override fun close() = Unit
      }
    }

    fakeFlattener.exportCleanPdf(
      pageCount = 2,
      renderPage = { pageNumber ->
        renderedPages.add(pageNumber)
        createBitmap(80, 100).apply { eraseColor(Color.WHITE) }
      },
      regionsByPage = mapOf(1 to listOf(NormalizedRect(0.1f, 0.1f, 0.5f, 0.5f))),
      outputFile = outFile,
      watermark = WatermarkConfig("CONFIDENTIAL"),
      pageSizesPt = mapOf(1 to (595 to 842)),
    )

    assertThat(renderedPages).containsExactly(1, 2).inOrder()
    assertThat(writtenPages).containsExactly(Triple(1, 595, 842), Triple(2, 80, 100)).inOrder()
    assertThat(page1RedactedPixel).isEqualTo(Color.BLACK)
    assertThat(outFile.length()).isGreaterThan(0L)

    var threw = false
    try {
      fakeFlattener.exportCleanPdf(
        pageCount = 0,
        renderPage = { createBitmap(10, 10) },
        regionsByPage = emptyMap(),
        outputFile = tempFolder.newFile("invalid.pdf"),
      )
    } catch (_: IllegalArgumentException) {
      threw = true
    }
    assertThat(threw).isTrue()
  }
}
