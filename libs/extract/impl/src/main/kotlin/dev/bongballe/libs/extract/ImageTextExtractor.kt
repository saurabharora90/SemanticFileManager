package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import androidx.core.graphics.get
import androidx.exifinterface.media.ExifInterface
import dev.bongballe.libs.model.DocumentPage
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Extracts text and normalized [dev.bongballe.libs.model.TextBox] coordinates from image files
 * using [OcrRecognizer] with bounded decoding, EXIF orientation normalization, and a fast
 * document-vs-photo heuristic filter for non-screenshot images.
 */
internal class ImageTextExtractor(
  private val ocrRecognizer: OcrRecognizer,
  private val gateNonScreenshotPhotos: Boolean = true,
) {

  suspend fun extractPages(
    file: File,
    pageRange: IntRange? = null,
    bypassPhotoFilter: Boolean = false,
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
      return emptyList()
    }
    return try {
      val shouldSkip = gateNonScreenshotPhotos &&
        !bypassPhotoFilter &&
        !isScreenshotPath(file) &&
        !looksLikeDocumentOrScan(bitmap)
      if (shouldSkip) {
        logcat(LogPriority.DEBUG) {
          "Skipped non-document photo for OCR: ${file.name} (${bitmap.width}x${bitmap.height})"
        }
        return emptyList()
      }
      val ocr = ocrRecognizer.recognize(bitmap)
      logcat(LogPriority.DEBUG) {
        "Image OCR complete: ${file.name}, chars=${ocr.text.length}, boxes=${ocr.textBoxes.size}"
      }
      listOf(
        DocumentPage(
          pageNumber = 1,
          text = ocr.text,
          textBoxes = ocr.textBoxes,
        ),
      )
    } finally {
      bitmap.recycle()
    }
  }

  internal companion object {
    const val MAX_OCR_DIMENSION_PX = 2048
    private const val SAMPLE_GRID = 24
    private const val MAX_PHOTO_SATURATION = 0.28f
    private const val MIN_DOCUMENT_LIGHT_OR_DARK_RATIO = 0.45f

    fun isScreenshotPath(file: File): Boolean {
      val normalized = file.path.lowercase(Locale.US)
      return normalized.contains("/screenshots/") || file.name.lowercase(Locale.US).startsWith("screenshot")
    }

    /**
     * Fast (~5 ms) heuristic separating scanned/printed documents (predominantly neutral/low-saturation
     * light or dark backgrounds) from colorful camera photos (landscapes, portraits, food).
     */
    fun looksLikeDocumentOrScan(bitmap: Bitmap): Boolean {
      if (bitmap.width <= 0 || bitmap.height <= 0) return false
      val stepX = maxOf(1, bitmap.width / SAMPLE_GRID)
      val stepY = maxOf(1, bitmap.height / SAMPLE_GRID)
      var total = 0
      var lowSatCount = 0
      var extremeLumaCount = 0
      val hsv = FloatArray(3)

      var y = 0
      while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
          val pixel = bitmap[x, y]
          Color.colorToHSV(pixel, hsv)
          if (hsv[1] <= MAX_PHOTO_SATURATION) lowSatCount++
          if (hsv[2] >= 0.75f || hsv[2] <= 0.22f) extremeLumaCount++
          total++
          x += stepX
        }
        y += stepY
      }
      if (total == 0) return false
      val lowSatRatio = lowSatCount.toFloat() / total
      val extremeRatio = extremeLumaCount.toFloat() / total
      return lowSatRatio >= 0.55f && extremeRatio >= MIN_DOCUMENT_LIGHT_OR_DARK_RATIO
    }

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
