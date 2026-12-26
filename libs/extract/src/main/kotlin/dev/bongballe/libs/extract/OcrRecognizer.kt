package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal data class OcrResult(val text: String, val textBoxes: List<TextBox>) {
  companion object {
    val EMPTY = OcrResult(text = "", textBoxes = emptyList())
  }
}

internal interface OcrRecognizer {
  suspend fun recognize(bitmap: Bitmap): OcrResult
}

internal object NoOpOcrRecognizer : OcrRecognizer {
  override suspend fun recognize(bitmap: Bitmap): OcrResult = OcrResult.EMPTY
}

/**
 * Bundled offline Latin OCR powered by ML Kit Text Recognition (`com.google.mlkit:text-recognition`).
 * Model weights are bundled inside the APK, requiring zero network access.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<OcrRecognizer>())
@Inject
internal class MlKitOcrRecognizer :
  OcrRecognizer,
  Closeable {

  private val recognizer: TextRecognizer by lazy {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  override suspend fun recognize(bitmap: Bitmap): OcrResult {
    if (bitmap.width <= 0 || bitmap.height <= 0) return OcrResult.EMPTY
    val inputImage = InputImage.fromBitmap(bitmap, 0)
    val result: Text = recognizer.process(inputImage).awaitResult()
    return mapMlKitResult(result, bitmap.width, bitmap.height)
  }

  override fun close() {
    recognizer.close()
  }

  internal companion object {
    fun mapMlKitResult(result: Text, imageWidth: Int, imageHeight: Int): OcrResult {
      if (imageWidth <= 0 || imageHeight <= 0) return OcrResult.EMPTY
      val boxes = mutableListOf<TextBox>()
      val lines = mutableListOf<String>()
      for (block in result.textBlocks) {
        for (line in block.lines) {
          val lineText = line.text.trim()
          if (lineText.isEmpty()) continue
          lines.add(lineText)
          val rect = line.boundingBox?.let { normalizeBoundingBox(it, imageWidth, imageHeight) }
          if (rect != null) {
            boxes.add(TextBox(text = lineText, bounds = rect))
          }
        }
      }
      val fullText = if (lines.isNotEmpty()) lines.joinToString("\n") else result.text.trim()
      return OcrResult(text = fullText, textBoxes = boxes)
    }

    fun normalizeBoundingBox(rect: Rect, imageWidth: Int, imageHeight: Int): NormalizedRect? {
      if (imageWidth <= 0 || imageHeight <= 0) return null
      val left = (rect.left.toFloat() / imageWidth).coerceIn(0f, 1f)
      val top = (rect.top.toFloat() / imageHeight).coerceIn(0f, 1f)
      val right = (rect.right.toFloat() / imageWidth).coerceIn(left, 1f)
      val bottom = (rect.bottom.toFloat() / imageHeight).coerceIn(top, 1f)
      if (right <= left || bottom <= top) return null
      return NormalizedRect(left = left, top = top, right = right, bottom = bottom)
    }
  }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
  addOnSuccessListener { value ->
    if (continuation.isActive) {
      continuation.resume(value)
    }
  }
  addOnFailureListener { error ->
    if (continuation.isActive) {
      continuation.resumeWithException(error)
    }
  }
  addOnCanceledListener {
    continuation.cancel()
  }
}
