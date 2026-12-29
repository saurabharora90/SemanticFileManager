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
import java.io.Closeable
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal data class OcrResult(val text: String, val textBoxes: List<TextBox>) {
  companion object {
    val EMPTY = OcrResult(text = "", textBoxes = emptyList())
  }
}

internal interface OcrRecognizer {
  suspend fun recognize(bitmap: Bitmap): OcrResult
}

/**
 * Bundled offline Latin OCR powered by ML Kit Text Recognition (`com.google.mlkit:text-recognition`).
 * Emits word-level `TextBox` coordinates (`line.elements`, falling back to `line` when elements are
 * absent) so Share Clean redacts exact sensitive tokens instead of full lines.
 */
internal class MlKitOcrRecognizer :
  OcrRecognizer,
  Closeable {

  private val recognizerLazy: Lazy<TextRecognizer> = lazy {
    logcat(LogPriority.INFO) { "Initializing bundled Latin ML Kit TextRecognizer" }
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun recognize(bitmap: Bitmap): OcrResult {
    if (bitmap.width <= 0 || bitmap.height <= 0) return OcrResult.EMPTY
    val startMark = TimeSource.Monotonic.markNow()
    return try {
      val inputImage = InputImage.fromBitmap(bitmap, 0)
      val result: Text = recognizerLazy.value.process(inputImage).awaitResult()
      val mapped = mapMlKitResult(result, bitmap.width, bitmap.height)
      val elapsedMs = startMark.elapsedNow().inWholeMilliseconds
      logcat(LogPriority.DEBUG) {
        "OCR complete: ${bitmap.width}x${bitmap.height}, elapsedMs=$elapsedMs, " +
          "chars=${mapped.text.length}, boxes=${mapped.textBoxes.size}"
      }
      mapped
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      logcat(LogPriority.ERROR) { "OCR failed for ${bitmap.width}x${bitmap.height}: ${e.asLog()}" }
      throw e
    }
  }

  override fun close() {
    if (recognizerLazy.isInitialized()) {
      recognizerLazy.value.close()
    }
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
          val elementBoxes = line.elements.mapNotNull { element ->
            val word = element.text.trim()
            val rect = element.boundingBox?.let { normalizeBoundingBox(it, imageWidth, imageHeight) }
            if (word.isNotEmpty() && rect != null) TextBox(text = word, bounds = rect) else null
          }
          if (elementBoxes.isNotEmpty()) {
            boxes.addAll(elementBoxes)
          } else {
            val rect = line.boundingBox?.let { normalizeBoundingBox(it, imageWidth, imageHeight) }
            if (rect != null) {
              boxes.add(TextBox(text = lineText, bounds = rect))
            }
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

private val DIRECT_EXECUTOR = Executor(Runnable::run)

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
  addOnSuccessListener(DIRECT_EXECUTOR) { value ->
    if (continuation.isActive) {
      continuation.resume(value)
    }
  }
  addOnFailureListener(DIRECT_EXECUTOR) { error ->
    if (continuation.isActive) {
      continuation.resumeWithException(error)
    }
  }
  addOnCanceledListener(DIRECT_EXECUTOR) {
    continuation.cancel()
  }
}
