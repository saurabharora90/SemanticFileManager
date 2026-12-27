package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import java.io.File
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
class OcrExtractionTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private class FakeOcrRecognizer(private val response: (Bitmap) -> OcrResult) : OcrRecognizer {
    var invocationCount = 0
      private set

    override suspend fun recognize(bitmap: Bitmap): OcrResult {
      invocationCount++
      return response(bitmap)
    }
  }

  @Test
  fun screenshotAndDocumentImages_runOcrWhileColorfulPhotosAreSkipped(): Unit = runBlocking {
    val screenshotsDir = tempFolder.newFolder("Pictures", "Screenshots")
    val screenshot = writeSolidPng(File(screenshotsDir, "receipt.png"), width = 300, height = 200, color = Color.RED)
    val cameraDir = tempFolder.newFolder("DCIM", "Camera")
    val landscapePhoto =
      writeSolidPng(File(cameraDir, "sunset.png"), width = 300, height = 200, color = Color.rgb(255, 80, 0))
    val whiteScan = writeSolidPng(File(cameraDir, "scan.png"), width = 300, height = 200, color = Color.WHITE)

    val box = TextBox(text = "$42.50", bounds = NormalizedRect(0.2f, 0.2f, 0.5f, 0.3f))
    val fakeOcr = FakeOcrRecognizer { OcrResult("Total $42.50", listOf(box)) }
    val extractor = DefaultDocumentExtractor(
      pdfExtractor = PdfTextExtractor(fakeOcr),
      docxExtractor = DocxTextExtractor(),
      plainTextExtractor = PlainTextExtractor(),
      imageExtractor = ImageTextExtractor(fakeOcr),
      ioContext = Dispatchers.Unconfined,
    )

    // Screenshots always run OCR regardless of color.
    val screenshotPages = extractor.extractPages(screenshot, DocumentType.IMAGE)
    assertThat(screenshotPages).hasSize(1)
    assertThat(screenshotPages[0].textBoxes).containsExactly(box)

    // White document scan passes heuristic and runs OCR.
    assertThat(extractor.extractPages(whiteScan, DocumentType.IMAGE)).hasSize(1)

    // Saturated non-screenshot camera photo is skipped by doc-vs-photo heuristic.
    assertThat(extractor.extractPages(landscapePhoto, DocumentType.IMAGE)).isEmpty()
    assertThat(fakeOcr.invocationCount).isEqualTo(2)

    // Explicit Share Clean redaction layout bypasses the photo filter.
    val forcedLayout = extractor.extractPageLayoutForRedaction(landscapePhoto, DocumentType.IMAGE, pageNumber = 1)
    assertThat(forcedLayout?.textBoxes).containsExactly(box)
    assertThat(fakeOcr.invocationCount).isEqualTo(3)
  }

  @Test
  fun pdfExtractor_fallsBackToOcrOnBlankTextLayerPageAndSupportsRedactionLayout(): Unit = runBlocking {
    val pdf = tempFolder.newFile("scanned.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46)) }
    val ocrBox = TextBox(text = "123-45-6789", bounds = NormalizedRect(0.1f, 0.1f, 0.4f, 0.2f))
    val fakeOcr = FakeOcrRecognizer { OcrResult("SSN 123-45-6789", listOf(ocrBox)) }

    val backend = object : PdfDocumentBackend {
      override fun pageCount(file: File): Int = 2
      override suspend fun extractPages(
        file: File,
        pageRange: IntRange?,
        ocrRecognizer: OcrRecognizer,
      ): List<DocumentPage> {
        val dummyBitmap = createBitmap(200, 300)
        return try {
          val ocr = ocrRecognizer.recognize(dummyBitmap)
          listOf(
            DocumentPage(pageNumber = 1, text = ocr.text, textBoxes = ocr.textBoxes),
            DocumentPage(pageNumber = 2, text = "Native digital page text"),
          )
        } finally {
          dummyBitmap.recycle()
        }
      }

      override suspend fun renderAndOcrPage(
        file: File,
        pageNumber: Int,
        ocrRecognizer: OcrRecognizer,
      ): DocumentPage {
        val dummyBitmap = createBitmap(200, 300)
        return try {
          val ocr = ocrRecognizer.recognize(dummyBitmap)
          DocumentPage(pageNumber = pageNumber, text = ocr.text, textBoxes = ocr.textBoxes)
        } finally {
          dummyBitmap.recycle()
        }
      }
    }

    val pdfExtractor = PdfTextExtractor(fakeOcr, backend)
    val pages = pdfExtractor.extractPages(pdf)
    assertThat(pages).hasSize(2)
    assertThat(pages[0].text).isEqualTo("SSN 123-45-6789")
    assertThat(pages[0].textBoxes).containsExactly(ocrBox)
    assertThat(pages[1].textBoxes).isEmpty()

    val layoutForDigitalPage = pdfExtractor.extractPageLayoutForRedaction(pdf, pageNumber = 2)
    assertThat(layoutForDigitalPage?.textBoxes).containsExactly(ocrBox)
    assertThat(fakeOcr.invocationCount).isEqualTo(2)
  }

  @Test
  fun boundingBoxNormalization_andLazyCloseGuard_workSafely() {
    assertThat(MlKitOcrRecognizer.normalizeBoundingBox(Rect(100, 50, 300, 150), 400, 200))
      .isEqualTo(NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f))
    assertThat(MlKitOcrRecognizer.normalizeBoundingBox(Rect(-10, -10, 500, 500), 400, 200))
      .isEqualTo(NormalizedRect(0f, 0f, 1f, 1f))
    assertThat(MlKitOcrRecognizer.normalizeBoundingBox(Rect(10, 10, 10, 20), 400, 200)).isNull()

    // Closing an unused MlKitOcrRecognizer must not initialize ML Kit or throw.
    MlKitOcrRecognizer().close()
  }

  @Test
  fun exifRotatedJpeg_isRotatedUprightBeforeOcr(): Unit = runBlocking {
    val file = tempFolder.newFile("rotated_scan.jpg")
    val bitmap = createBitmap(320, 180).apply { eraseColor(Color.WHITE) }
    try {
      FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
    } finally {
      bitmap.recycle()
    }
    androidx.exifinterface.media.ExifInterface(file).apply {
      setAttribute(
        androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString(),
      )
      saveAttributes()
    }

    var observedWidth = 0
    var observedHeight = 0
    val fakeOcr = FakeOcrRecognizer { input ->
      observedWidth = input.width
      observedHeight = input.height
      OcrResult("Rotated scan", emptyList())
    }
    val imageExtractor = ImageTextExtractor(fakeOcr)
    val pages = imageExtractor.extractPages(file)

    assertThat(pages).hasSize(1)
    assertThat(observedWidth).isEqualTo(180)
    assertThat(observedHeight).isEqualTo(320)
  }

  private fun writeSolidPng(file: File, width: Int, height: Int, color: Int): File {
    val bitmap = createBitmap(width, height).apply { eraseColor(color) }
    try {
      FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    } finally {
      bitmap.recycle()
    }
    return file
  }
}
