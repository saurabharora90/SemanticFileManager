package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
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
    var lastBitmapWidth = 0
      private set
    var lastBitmapHeight = 0
      private set

    override suspend fun recognize(bitmap: Bitmap): OcrResult {
      invocationCount++
      lastBitmapWidth = bitmap.width
      lastBitmapHeight = bitmap.height
      return response(bitmap)
    }
  }

  @Test
  fun imageExtraction_runsOcrAndReturnsNormalizedBoxes(): Unit = runBlocking {
    val screenshot = writePng("receipt.png", width = 400, height = 200)
    val expectedBox = TextBox(
      text = "Total Due: $42.50",
      bounds = NormalizedRect(left = 0.1f, top = 0.2f, right = 0.8f, bottom = 0.35f),
    )
    val fakeOcr = FakeOcrRecognizer {
      OcrResult(text = "Total Due: $42.50", textBoxes = listOf(expectedBox))
    }
    val extractor = DefaultDocumentExtractor(
      pdfExtractor = PdfTextExtractor(fakeOcr),
      docxExtractor = DocxTextExtractor(),
      plainTextExtractor = PlainTextExtractor(),
      imageExtractor = ImageTextExtractor(fakeOcr),
      ioContext = Dispatchers.Unconfined,
    )

    val pages = extractor.extractPages(screenshot, DocumentType.IMAGE)

    assertThat(fakeOcr.invocationCount).isEqualTo(1)
    assertThat(fakeOcr.lastBitmapWidth).isEqualTo(400)
    assertThat(fakeOcr.lastBitmapHeight).isEqualTo(200)
    assertThat(pages).hasSize(1)
    assertThat(pages[0].pageNumber).isEqualTo(1)
    assertThat(pages[0].text).isEqualTo("Total Due: $42.50")
    assertThat(pages[0].textBoxes).containsExactly(expectedBox)
  }

  @Test
  fun imageExtraction_respectsPageRangeAndMissingFile(): Unit = runBlocking {
    val screenshot = writePng("id_card.png", width = 100, height = 100)
    val fakeOcr = FakeOcrRecognizer { OcrResult("ID", emptyList()) }
    val imageExtractor = ImageTextExtractor(fakeOcr)

    assertThat(imageExtractor.extractPages(screenshot, pageRange = 2..3)).isEmpty()
    assertThat(fakeOcr.invocationCount).isEqualTo(0)

    val missing = File(tempFolder.root, "missing.png")
    assertThrows(FileNotFoundException::class.java) {
      runBlocking { imageExtractor.extractPages(missing) }
    }
  }

  @Test
  fun imageExtraction_corruptFileReturnsEmptyWithoutCrash(): Unit = runBlocking {
    val corrupt = tempFolder.newFile("corrupt.png").apply {
      writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
    }
    val fakeOcr = FakeOcrRecognizer { OcrResult("unreachable", emptyList()) }
    val imageExtractor = ImageTextExtractor(fakeOcr)

    assertThat(imageExtractor.extractPages(corrupt)).isEmpty()
    assertThat(fakeOcr.invocationCount).isEqualTo(0)
  }

  @Test
  fun boundingBoxNormalization_clampsAndRejectsDegenerateRects() {
    val normal = MlKitOcrRecognizer.normalizeBoundingBox(
      rect = Rect(100, 50, 300, 150),
      imageWidth = 400,
      imageHeight = 200,
    )
    assertThat(normal).isEqualTo(NormalizedRect(left = 0.25f, top = 0.25f, right = 0.75f, bottom = 0.75f))

    val outOfBounds = MlKitOcrRecognizer.normalizeBoundingBox(
      rect = Rect(-20, -10, 500, 250),
      imageWidth = 400,
      imageHeight = 200,
    )
    assertThat(outOfBounds).isEqualTo(NormalizedRect(left = 0f, top = 0f, right = 1f, bottom = 1f))

    assertThat(
      MlKitOcrRecognizer.normalizeBoundingBox(Rect(100, 100, 100, 150), 400, 200),
    ).isNull()
    assertThat(
      MlKitOcrRecognizer.normalizeBoundingBox(Rect(10, 10, 20, 20), 0, 200),
    ).isNull()
  }

  @Test
  fun bitmapDownsamplingAndPdfRenderDimensions_stayWithinBounds() {
    assertThat(ImageTextExtractor.computeInSampleSize(1024, 768, 2048)).isEqualTo(1)
    assertThat(ImageTextExtractor.computeInSampleSize(4000, 3000, 2048)).isEqualTo(2)
    assertThat(ImageTextExtractor.computeInSampleSize(8200, 4000, 2048)).isEqualTo(8)

    // Standard US Letter PDF (612x792 pt) upscales 2x for crisp OCR.
    assertThat(PdfTextExtractor.computeRenderDimensions(612, 792, 2048)).isEqualTo(1224 to 1584)
    // Oversized architectural PDF caps longest side at 2048 px.
    assertThat(PdfTextExtractor.computeRenderDimensions(4096, 2048, 2048)).isEqualTo(2048 to 1024)
    assertThat(PdfTextExtractor.computeRenderDimensions(0, 792, 2048)).isEqualTo(0 to 0)
  }

  private fun writePng(name: String, width: Int, height: Int): File {
    val file = tempFolder.newFile(name)
    val bitmap = createBitmap(width, height)
    try {
      FileOutputStream(file).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
      }
    } finally {
      bitmap.recycle()
    }
    return file
  }
}
