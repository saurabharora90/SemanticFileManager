package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val fallbackFlags = mutableListOf<Boolean>()
    val recycleFlags = mutableListOf<Boolean>()

    override suspend fun recognize(
      bitmap: Bitmap,
      allowScriptFallback: Boolean,
      recycleBitmap: Boolean,
    ): OcrResult {
      invocationCount++
      fallbackFlags.add(allowScriptFallback)
      recycleFlags.add(recycleBitmap)
      return response(bitmap)
    }
  }

  @Test
  fun allImages_runOcrAndReturnEmptyWhenNoTextFound(): Unit = runBlocking {
    val screenshotsDir = tempFolder.newFolder("Pictures", "Screenshots")
    val screenshot = writeSolidPng(File(screenshotsDir, "receipt.png"), width = 300, height = 200, color = Color.RED)
    val cameraDir = tempFolder.newFolder("DCIM", "Camera")
    val colorfulIdPhoto =
      writeSolidPng(File(cameraDir, "id_on_desk.png"), width = 300, height = 200, color = Color.rgb(255, 80, 0))
    val blankPhoto = writeSolidPng(File(cameraDir, "sky.png"), width = 300, height = 200, color = Color.BLUE)

    val box = TextBox(text = "$42.50", bounds = NormalizedRect(0.2f, 0.2f, 0.5f, 0.3f))
    val fakeOcr = FakeOcrRecognizer { bitmap ->
      if (bitmap[0, 0] == Color.BLUE) {
        OcrResult.EMPTY
      } else {
        OcrResult("Total $42.50", listOf(box))
      }
    }
    val extractor = DefaultDocumentExtractor(
      pdfExtractor = PdfTextExtractor(fakeOcr),
      docxExtractor = DocxTextExtractor(),
      plainTextExtractor = PlainTextExtractor(),
      imageExtractor = ImageTextExtractor(fakeOcr),
      ioContext = Dispatchers.Unconfined,
    )

    val screenshotPages = extractor.extractPages(screenshot, DocumentType.IMAGE)
    assertThat(screenshotPages).hasSize(1)
    assertThat(screenshotPages[0].textBoxes).containsExactly(box)

    // Colorful non-screenshot camera photo (e.g., ID on a desk) now runs OCR directly.
    val cameraPages = extractor.extractPages(colorfulIdPhoto, DocumentType.IMAGE)
    assertThat(cameraPages).hasSize(1)
    assertThat(cameraPages[0].textBoxes).containsExactly(box)

    // Blank OCR result produces no DocumentPage.
    assertThat(extractor.extractPages(blankPhoto, DocumentType.IMAGE)).isEmpty()
    assertThat(fakeOcr.invocationCount).isEqualTo(3)
    assertThat(fakeOcr.fallbackFlags).containsExactly(false, false, false).inOrder()

    // Share Clean layout extraction allows fallback to Latin for immediate redaction.
    val forcedLayout = extractor.extractPageLayoutForRedaction(colorfulIdPhoto, DocumentType.IMAGE, pageNumber = 1)
    assertThat(forcedLayout?.textBoxes).containsExactly(box)
    assertThat(fakeOcr.invocationCount).isEqualTo(4)
    assertThat(fakeOcr.fallbackFlags.last()).isTrue()
  }

  @Test
  fun resolveOcrScript_selectsMatchingScriptFromLocalePriorityOrder() {
    assertThat(resolveOcrScript(listOf(java.util.Locale.forLanguageTag("en-US")))).isEqualTo(OcrScript.LATIN)
    assertThat(resolveOcrScript(listOf(java.util.Locale.forLanguageTag("hi-IN")))).isEqualTo(OcrScript.DEVANAGARI)
    assertThat(resolveOcrScript(listOf(java.util.Locale.forLanguageTag("mr-IN")))).isEqualTo(OcrScript.DEVANAGARI)
    assertThat(resolveOcrScript(listOf(java.util.Locale.forLanguageTag("zh-Hans-CN")))).isEqualTo(OcrScript.CHINESE)
    assertThat(resolveOcrScript(listOf(java.util.Locale.forLanguageTag("ja-JP")))).isEqualTo(OcrScript.JAPANESE)
    assertThat(resolveOcrScript(listOf(java.util.Locale.forLanguageTag("ko-KR")))).isEqualTo(OcrScript.KOREAN)
    assertThat(
      resolveOcrScript(
        listOf(
          java.util.Locale.forLanguageTag("en-GB"),
          java.util.Locale.forLanguageTag("ja-JP"),
        ),
      ),
    ).isEqualTo(OcrScript.JAPANESE)
    assertThat(resolveOcrScript(emptyList())).isEqualTo(OcrScript.LATIN)
  }

  @Test
  fun mlKitOcrRecognizer_requestsInstallOnceThrowsWhenNoFallbackAndFallsBackWhenAllowed(): Unit = runBlocking {
    com.google.mlkit.common.sdkinternal.MlKitContext.initializeIfNeeded(
      org.robolectric.RuntimeEnvironment.getApplication(),
    )
    var currentLocale = "hi-IN"
    val calledScripts = mutableListOf<OcrScript>()
    val installRequests = mutableListOf<OcrScript>()
    var pendingDevanagariFailure: (() -> Unit)? = null
    var failLatin = false

    val recognizer = MlKitOcrRecognizer(
      localesProvider = { listOf(java.util.Locale.forLanguageTag(currentLocale)) },
      clientFactory = { script ->
        fakeTextRecognizer {
          calledScripts.add(script)
          when {
            script == OcrScript.DEVANAGARI ->
              com.google.android.gms.tasks.Tasks.forException(
                com.google.mlkit.common.MlKitException(
                  "Model not downloaded",
                  com.google.mlkit.common.MlKitException.UNAVAILABLE,
                ),
              )
            script == OcrScript.LATIN && failLatin ->
              com.google.android.gms.tasks.Tasks.forException(
                com.google.mlkit.common.MlKitException(
                  "Latin unavailable",
                  com.google.mlkit.common.MlKitException.UNAVAILABLE,
                ),
              )
            else ->
              com.google.android.gms.tasks.Tasks.forResult(
                com.google.mlkit.vision.text.Text(
                  "Result for $script",
                  emptyList<com.google.mlkit.vision.text.Text.TextBlock>(),
                ),
              )
          }
        }
      },
      moduleInstallRequester = { script, _, onFailure ->
        installRequests.add(script)
        if (script == OcrScript.DEVANAGARI && installRequests.count { it == OcrScript.DEVANAGARI } == 1) {
          // Simulate transient failure on first Devanagari install request only on second pass below.
          pendingDevanagariFailure = onFailure
        }
      },
    )

    val bitmap = createBitmap(32, 32).apply { eraseColor(Color.WHITE) }
    try {
      // Indexing call (allowScriptFallback = false) throws instead of caching degraded Latin OCR.
      val indexingError = try {
        recognizer.recognize(bitmap, allowScriptFallback = false)
        null
      } catch (e: OcrUnavailableException) {
        e
      }
      assertThat(indexingError).isNotNull()
      assertThat(indexingError?.scriptName).isEqualTo(OcrScript.DEVANAGARI.name)
      assertThat(calledScripts).containsExactly(OcrScript.DEVANAGARI)
      assertThat(installRequests).containsExactly(OcrScript.DEVANAGARI)

      // Interactive Share Clean (allowScriptFallback = true) falls back to Latin without duplicate install request.
      calledScripts.clear()
      val fallbackResult = recognizer.recognize(bitmap, allowScriptFallback = true)
      assertThat(calledScripts).containsExactly(OcrScript.DEVANAGARI, OcrScript.LATIN).inOrder()
      assertThat(fallbackResult.text).isEqualTo("Result for LATIN")
      assertThat(installRequests).containsExactly(OcrScript.DEVANAGARI)

      // After a transient install failure callback fires, a subsequent call retries the module install request.
      pendingDevanagariFailure?.invoke()
      pendingDevanagariFailure = null
      calledScripts.clear()
      recognizer.recognize(bitmap, allowScriptFallback = true)
      assertThat(installRequests).containsExactly(OcrScript.DEVANAGARI, OcrScript.DEVANAGARI).inOrder()

      // If Latin fallback also throws MlKitException, wrap as OcrUnavailableException and request install.
      failLatin = true
      val doubleFailure = try {
        recognizer.recognize(bitmap, allowScriptFallback = true)
        null
      } catch (e: OcrUnavailableException) {
        e
      }
      assertThat(doubleFailure?.scriptName).isEqualTo(OcrScript.LATIN.name)
      assertThat(installRequests).containsExactly(OcrScript.DEVANAGARI, OcrScript.DEVANAGARI, OcrScript.LATIN).inOrder()

      // Dynamic locale change selects the new script immediately without recreating recognizer.
      failLatin = false
      currentLocale = "ja-JP"
      calledScripts.clear()
      val japaneseResult = recognizer.recognize(bitmap, allowScriptFallback = false)
      assertThat(calledScripts).containsExactly(OcrScript.JAPANESE)
      assertThat(japaneseResult.text).isEqualTo("Result for JAPANESE")
    } finally {
      bitmap.recycle()
      recognizer.close()
    }
  }

  private fun fakeTextRecognizer(
    onProcess: () -> com.google.android.gms.tasks.Task<com.google.mlkit.vision.text.Text>,
  ): com.google.mlkit.vision.text.TextRecognizer =
    object : com.google.mlkit.vision.text.TextRecognizer {
      override fun getOptionalFeatures(): Array<com.google.android.gms.common.Feature> = emptyArray()
      override fun getDetectorType(): Int = 0
      override fun process(image: com.google.mlkit.vision.common.InputImage) = onProcess()
      override fun process(image: com.google.android.odml.image.MlImage) = error("Unused")
      override fun process(p0: Bitmap, p1: Int) = error("Unused")
      override fun process(p0: android.media.Image, p1: Int) = error("Unused")
      override fun process(p0: android.media.Image, p1: Int, p2: android.graphics.Matrix) = error("Unused")
      override fun process(p0: java.nio.ByteBuffer, p1: Int, p2: Int, p3: Int, p4: Int) = error("Unused")
      override fun close() = Unit
    }

  @Test
  fun defaultDocumentExtractor_delegatesOcrEnabledAndPageRangeWithoutRunningImageOcrWhenDisabled(): Unit =
    runBlocking {
      val pdf = tempFolder.newFile("scanned.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46)) }
      val fakeOcr = FakeOcrRecognizer { OcrResult("unused", emptyList()) }
      var capturedRange: IntRange? = null
      var capturedOcrEnabled: Boolean? = null
      var capturedRedactionPage: Int? = null
      val recordingBackend = object : PdfDocumentBackend {
        override fun pageCount(file: File): Int = 2
        override suspend fun extractPages(
          file: File,
          pageRange: IntRange?,
          ocrRecognizer: OcrRecognizer,
          ocrEnabled: Boolean,
        ): List<DocumentPage> {
          capturedRange = pageRange
          capturedOcrEnabled = ocrEnabled
          return emptyList()
        }

        override suspend fun renderAndOcrPage(
          file: File,
          pageNumber: Int,
          ocrRecognizer: OcrRecognizer,
        ): DocumentPage? {
          capturedRedactionPage = pageNumber
          return null
        }
      }
      val extractor = DefaultDocumentExtractor(
        pdfExtractor = PdfTextExtractor(fakeOcr, recordingBackend),
        docxExtractor = DocxTextExtractor(),
        plainTextExtractor = PlainTextExtractor(),
        imageExtractor = ImageTextExtractor(fakeOcr),
        ioContext = Dispatchers.Unconfined,
      )

      extractor.extractPages(pdf, DocumentType.PDF, pageRange = 2..4, ocrEnabled = false)
      assertThat(capturedRange).isEqualTo(2..4)
      assertThat(capturedOcrEnabled).isFalse()

      extractor.extractPageLayoutForRedaction(pdf, DocumentType.PDF, pageNumber = 3)
      assertThat(capturedRedactionPage).isEqualTo(3)

      val image = writeSolidPng(tempFolder.newFile("disabled_ocr.png"), 64, 64, Color.RED)
      assertThat(extractor.extractPages(image, DocumentType.IMAGE, ocrEnabled = false)).isEmpty()
      assertThat(fakeOcr.invocationCount).isEqualTo(0)
    }

  @Test
  fun corruptImage_throwsIoExceptionInsteadOfReturningEmptyPages() {
    val corrupt = tempFolder.newFile("corrupt.jpg").apply { writeText("not an image") }
    val imageExtractor = ImageTextExtractor(FakeOcrRecognizer { OcrResult.EMPTY })
    val error = try {
      runBlocking { imageExtractor.extractPages(corrupt) }
      null
    } catch (e: java.io.IOException) {
      e
    }
    assertThat(error).isNotNull()
  }

  @Test
  fun recognize_cancelledMidTaskDefersBitmapRecycleUntilTaskCompletes(): Unit = runBlocking {
    com.google.mlkit.common.sdkinternal.MlKitContext.initializeIfNeeded(
      org.robolectric.RuntimeEnvironment.getApplication(),
    )
    val tcs = com.google.android.gms.tasks.TaskCompletionSource<com.google.mlkit.vision.text.Text>()
    val started = kotlinx.coroutines.CompletableDeferred<Unit>()
    val recognizer = MlKitOcrRecognizer(
      localesProvider = { listOf(java.util.Locale.US) },
      clientFactory = {
        fakeTextRecognizer {
          started.complete(Unit)
          tcs.task
        }
      },
    )
    val bitmap = createBitmap(32, 32).apply { eraseColor(Color.WHITE) }
    try {
      val job = launch(Dispatchers.Unconfined) {
        recognizer.recognize(bitmap, allowScriptFallback = false, recycleBitmap = true)
      }
      started.await()
      job.cancel()
      job.join()
      assertThat(bitmap.isRecycled).isFalse()

      tcs.setResult(
        com.google.mlkit.vision.text.Text(
          "done",
          emptyList<com.google.mlkit.vision.text.Text.TextBlock>(),
        ),
      )
      assertThat(bitmap.isRecycled).isTrue()
    } finally {
      if (!bitmap.isRecycled) bitmap.recycle()
      recognizer.close()
    }
  }

  @Test
  fun boundingBoxNormalization_andLazyCloseGuard_workSafely() {
    assertThat(MlKitOcrRecognizer.normalizeBoundingBox(Rect(100, 50, 300, 150), 400, 200))
      .isEqualTo(NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f))
    assertThat(MlKitOcrRecognizer.normalizeBoundingBox(Rect(-10, -10, 500, 500), 400, 200))
      .isEqualTo(NormalizedRect(0f, 0f, 1f, 1f))
    assertThat(MlKitOcrRecognizer.normalizeBoundingBox(Rect(10, 10, 10, 20), 400, 200)).isNull()

    // Closing an unused MlKitOcrRecognizer must not initialize ML Kit or throw.
    MlKitOcrRecognizer(org.robolectric.RuntimeEnvironment.getApplication()).close()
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
