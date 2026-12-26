package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException

/**
 * Extracts text and normalized [dev.bongballe.libs.model.TextBox] coordinates from image files
 * (screenshots, scans, photos) using [OcrRecognizer] with bounded bitmap decoding.
 */
@Inject
internal class ImageTextExtractor(private val ocrRecognizer: OcrRecognizer) {

  suspend fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
    if (pageRange != null && 1 !in pageRange) {
      return emptyList()
    }
    val bitmap = decodeBoundedBitmap(file, MAX_OCR_DIMENSION_PX) ?: return emptyList()
    return try {
      val ocr = ocrRecognizer.recognize(bitmap)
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

    fun decodeBoundedBitmap(file: File, maxDimensionPx: Int): Bitmap? {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.path, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return null
      }
      val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
      val decodeOptions = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }
      return BitmapFactory.decodeFile(file.path, decodeOptions)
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
