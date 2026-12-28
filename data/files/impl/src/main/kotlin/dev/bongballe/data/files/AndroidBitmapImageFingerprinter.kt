package dev.bongballe.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.IOException
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Computes EXIF-orientation-normalized 64-bit dHash and pixel dimensions for image files.
 */
@ContributesBinding(AppScope::class)
@Inject
class AndroidBitmapImageFingerprinter : ImageFingerprinter {

  override fun fingerprint(file: File): ImageFingerprint? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val rawWidth = bounds.outWidth
    val rawHeight = bounds.outHeight
    if (rawWidth <= 0 || rawHeight <= 0) {
      logcat(LogPriority.WARN) { "Failed to decode image bounds: ${file.name}" }
      return null
    }

    val orientation = readExifOrientation(file)
    val (orientedWidth, orientedHeight) = orientedDimensions(rawWidth, rawHeight, orientation)

    val decodeOptions = BitmapFactory.Options().apply {
      inSampleSize = computeInSampleSize(rawWidth, rawHeight, MAX_DECODE_DIMENSION)
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
    if (decoded == null) {
      logcat(LogPriority.WARN) { "Failed to decode image bitmap for fingerprint: ${file.name}" }
      return null
    }
    var oriented: Bitmap? = null
    return try {
      oriented = applyExifOrientation(decoded, orientation)
      val scaled = oriented.scale(DHashCalculator.GRID_WIDTH, DHashCalculator.GRID_HEIGHT)
      try {
        val pixels = IntArray(DHashCalculator.GRID_SIZE)
        scaled.getPixels(
          pixels,
          0,
          DHashCalculator.GRID_WIDTH,
          0,
          0,
          DHashCalculator.GRID_WIDTH,
          DHashCalculator.GRID_HEIGHT,
        )
        val luma = IntArray(DHashCalculator.GRID_SIZE) { i ->
          val pixel = pixels[i]
          (LUMA_R * Color.red(pixel) + LUMA_G * Color.green(pixel) + LUMA_B * Color.blue(pixel)) / LUMA_DIVISOR
        }
        ImageFingerprint(
          dHash = DHashCalculator.computeFromLumaGrid(luma),
          widthPx = orientedWidth,
          heightPx = orientedHeight,
        )
      } finally {
        if (scaled !== oriented) scaled.recycle()
      }
    } finally {
      if (oriented != null && oriented !== decoded) oriented.recycle()
      decoded.recycle()
    }
  }

  private fun readExifOrientation(file: File): Int =
    try {
      ExifInterface(file).getAttributeInt(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.ORIENTATION_NORMAL,
      )
    } catch (e: IOException) {
      logcat(LogPriority.DEBUG) { "Failed to read EXIF orientation for ${file.name}: ${e.asLog()}" }
      ExifInterface.ORIENTATION_NORMAL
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

  private fun orientedDimensions(width: Int, height: Int, orientation: Int): Pair<Int, Int> =
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90,
      ExifInterface.ORIENTATION_ROTATE_270,
      ExifInterface.ORIENTATION_TRANSPOSE,
      ExifInterface.ORIENTATION_TRANSVERSE,
      -> height to width
      else -> width to height
    }

  private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
    var sample = 1
    while (width / sample > maxDim || height / sample > maxDim) {
      sample *= 2
    }
    return sample
  }

  private companion object {
    const val MAX_DECODE_DIMENSION = 256
    const val LUMA_R = 299
    const val LUMA_G = 587
    const val LUMA_B = 114
    const val LUMA_DIVISOR = 1000
  }
}
