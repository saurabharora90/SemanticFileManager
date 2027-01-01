package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import dev.bongballe.libs.model.DocumentPage
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Extracts text and normalized [dev.bongballe.libs.model.TextBox] coordinates from image files
 * using [OcrRecognizer] with bounded decoding and EXIF orientation normalization.
 */
internal class ImageTextExtractor(private val ocrRecognizer: OcrRecognizer) {

  suspend fun extractPages(
    file: File,
    pageRange: IntRange? = null,
    allowScriptFallback: Boolean = false,
  ): List<DocumentPage> {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    if (pageRange != null && 1 !in pageRange) {
      return emptyList()
    }
    val bitmap = decodeOrientedBoundedBitmap(file, MAX_OCR_DIMENSION_PX)
    if (bitmap == null) {
      logcat(LogPriority.WARN) { "Failed to decode image bitmap: ${file.name}" }
      throw IOException("Failed to decode image bitmap: ${file.name}")
    }
    val ocr = ocrRecognizer.recognize(
      bitmap = bitmap,
      allowScriptFallback = allowScriptFallback,
      recycleBitmap = true,
    )
    logcat(LogPriority.DEBUG) {
      "Image OCR complete: ${file.name}, chars=${ocr.text.length}, boxes=${ocr.textBoxes.size}"
    }
    return if (ocr.text.isBlank() && ocr.textBoxes.isEmpty()) {
      emptyList()
    } else {
      listOf(
        DocumentPage(
          pageNumber = 1,
          text = ocr.text,
          textBoxes = ocr.textBoxes,
        ),
      )
    }
  }

  internal companion object {
    const val MAX_OCR_DIMENSION_PX = 2048

    fun decodeOrientedBoundedBitmap(file: File, maxDimensionPx: Int): Bitmap? {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.path, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

      val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
      val decodeOptions = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }
      val decoded = BitmapFactory.decodeFile(file.path, decodeOptions) ?: return null
      val orientation = try {
        ExifInterface(file).getAttributeInt(
          ExifInterface.TAG_ORIENTATION,
          ExifInterface.ORIENTATION_NORMAL,
        )
      } catch (e: IOException) {
        logcat(LogPriority.DEBUG) { "Failed to read EXIF orientation for ${file.name}: ${e.asLog()}" }
        ExifInterface.ORIENTATION_NORMAL
      }
      val oriented = applyExifOrientation(decoded, orientation)
      if (oriented !== decoded) {
        decoded.recycle()
      }
      return oriented
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
      val matrix = Matrix()
      when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
          matrix.postRotate(90f)
          matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
          matrix.postRotate(270f)
          matrix.postScale(-1f, 1f)
        }
        else -> return bitmap
      }
      return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    fun computeInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
      if (width <= 0 || height <= 0 || maxDimensionPx <= 0) return 1
      var sampleSize = 1
      while (width / sampleSize > maxDimensionPx || height / sampleSize > maxDimensionPx) {
        sampleSize *= 2
      }
      return sampleSize
    }
  }
}
