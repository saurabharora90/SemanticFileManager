package dev.bongballe.libs.redact

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.exifinterface.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.NormalizedRect
import java.io.FileOutputStream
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
      assertThat(flattened[40, 40]).isEqualTo(Color.BLACK)
      assertThat(flattened[5, 5]).isEqualTo(Color.WHITE)
      assertThat(flattened[90, 90]).isEqualTo(Color.WHITE)
    } finally {
      flattened.recycle()
      source.recycle()
    }
  }

  @Test
  fun exportCleanPng_stripsExifMetadataRedactsPixelsAndAppliesWatermark(): Unit = runBlocking {
    val jpegWithExif = tempFolder.newFile("source.jpg")
    val rawBitmap = createBitmap(160, 160).apply { eraseColor(Color.WHITE) }
    try {
      FileOutputStream(jpegWithExif).use { out ->
        rawBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
      }
    } finally {
      rawBitmap.recycle()
    }
    ExifInterface(jpegWithExif).apply {
      setAttribute(ExifInterface.TAG_MAKE, "TestCamera")
      setAttribute(ExifInterface.TAG_GPS_LATITUDE, "37/1,46/1,0/1")
      saveAttributes()
    }
    assertThat(ExifInterface(jpegWithExif).getAttribute(ExifInterface.TAG_MAKE)).isEqualTo("TestCamera")

    val decoded = requireNotNull(BitmapFactory.decodeFile(jpegWithExif.path))
    val outFile = tempFolder.newFile("clean.png")
    try {
      flattener.exportCleanPng(
        source = decoded,
        regions = listOf(NormalizedRect(0f, 0f, 0.5f, 0.5f)),
        outputFile = outFile,
        watermark = WatermarkConfig("FOR LANDLORD ONLY"),
      )
      val exif = ExifInterface(outFile)
      assertThat(exif.getAttribute(ExifInterface.TAG_MAKE)).isNull()
      assertThat(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)).isNull()

      val exported = requireNotNull(BitmapFactory.decodeFile(outFile.path))
      try {
        // Inside redacted region -> solid black.
        assertThat(exported[20, 20]).isEqualTo(Color.BLACK)
        // Outside redacted region -> watermark must have altered at least some white pixels.
        var sawNonWhiteOutsideRedaction = false
        for (y in 85 until exported.height) {
          for (x in 0 until exported.width) {
            if (exported[x, y] != Color.WHITE) {
              sawNonWhiteOutsideRedaction = true
              break
            }
          }
          if (sawNonWhiteOutsideRedaction) break
        }
        assertThat(sawNonWhiteOutsideRedaction).isTrue()
      } finally {
        exported.recycle()
      }
    } finally {
      decoded.recycle()
    }
  }

  @Test
  fun computePdfPagePoints_scalesHighDpiBitmapsToA4LongEdge() {
    val (w, h) = DefaultShareCleanFlattener.computePdfPagePoints(1654, 2339)
    assertThat(h).isEqualTo(842)
    assertThat(w).isEqualTo(595)
    assertThat(DefaultShareCleanFlattener.computePdfPagePoints(0, 0)).isEqualTo(595 to 842)
    assertThat(DefaultShareCleanFlattener.computePdfPagePoints(400, 500)).isEqualTo(400 to 500)
  }

  @Test
  fun exportCleanPdf_streamsPagesFlattensAndRecyclesBitmapsAndRejectsInvalidPageCount(): Unit = runBlocking {
    val outFile = tempFolder.newFile("clean.pdf")
    val renderedBitmaps = mutableListOf<Bitmap>()
    val writtenPages = mutableListOf<Triple<Int, Int, Int>>()
    var page1RedactedPixel: Int? = null
    var page1HadWatermark = false
    var writeCalled = false
    var closeCalled = false

    val pdfFlattener = DefaultShareCleanFlattener(Dispatchers.Unconfined) {
      object : PdfDocumentWriter {
        override fun addPage(pageNumber: Int, widthPt: Int, heightPt: Int, bitmap: Bitmap) {
          writtenPages.add(Triple(pageNumber, widthPt, heightPt))
          if (pageNumber == 1) {
            page1RedactedPixel = bitmap[24, 30]
            outer@ for (y in 60 until bitmap.height) {
              for (x in 0 until bitmap.width) {
                if (bitmap[x, y] != Color.WHITE) {
                  page1HadWatermark = true
                  break@outer
                }
              }
            }
          }
        }

        override fun writeTo(outputFile: java.io.File) {
          writeCalled = (outputFile == outFile)
        }

        override fun close() {
          closeCalled = true
        }
      }
    }

    pdfFlattener.exportCleanPdf(
      pageCount = 2,
      renderPage = {
        val bmp = createBitmap(80, 100).apply { eraseColor(Color.WHITE) }
        renderedBitmaps.add(bmp)
        bmp
      },
      regionsByPage = mapOf(1 to listOf(NormalizedRect(0.1f, 0.1f, 0.5f, 0.5f))),
      outputFile = outFile,
      watermark = WatermarkConfig("CONFIDENTIAL"),
      pageSizesPt = mapOf(1 to (595 to 842)),
    )

    assertThat(renderedBitmaps).hasSize(2)
    assertThat(renderedBitmaps.all { it.isRecycled }).isTrue()
    assertThat(writtenPages).containsExactly(Triple(1, 595, 842), Triple(2, 80, 100)).inOrder()
    assertThat(page1RedactedPixel).isEqualTo(Color.BLACK)
    assertThat(page1HadWatermark).isTrue()
    assertThat(writeCalled).isTrue()
    assertThat(closeCalled).isTrue()

    var threw = false
    try {
      pdfFlattener.exportCleanPdf(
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
