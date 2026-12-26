package dev.bongballe.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.scale
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File

data class ImageFingerprint(val dHash: Long, val widthPx: Int, val heightPx: Int) {
  init {
    require(widthPx >= 1) { "widthPx must be positive (got $widthPx)." }
    require(heightPx >= 1) { "heightPx must be positive (got $heightPx)." }
  }
}

/**
 * Computes 64-bit difference hashes (dHash) over a 9x8 grayscale grid.
 * Because images are downscaled to 9x8 before comparing horizontal luminance gradients,
 * resolution changes and JPEG/WhatsApp recompression produce very small Hamming distances.
 */
object DHashCalculator {
  const val GRID_WIDTH = 9
  const val GRID_HEIGHT = 8
  const val GRID_SIZE = GRID_WIDTH * GRID_HEIGHT

  fun computeDHash(grayscale9x8: IntArray): Long {
    require(grayscale9x8.size == GRID_SIZE) {
      "Expected $GRID_SIZE grayscale pixels (9x8), got ${grayscale9x8.size}."
    }
    var hash = 0L
    var bit = 0
    for (row in 0 until GRID_HEIGHT) {
      val rowOffset = row * GRID_WIDTH
      for (col in 0 until GRID_WIDTH - 1) {
        if (grayscale9x8[rowOffset + col] > grayscale9x8[rowOffset + col + 1]) {
          hash = hash or (1L shl bit)
        }
        bit++
      }
    }
    return hash
  }

  fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}

interface ImageFingerprinter {
  fun fingerprint(file: File): ImageFingerprint?
}

@ContributesBinding(AppScope::class)
@Inject
internal class AndroidBitmapImageFingerprinter : ImageFingerprinter {
  override fun fingerprint(file: File): ImageFingerprint? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return null

    var sampleSize = 1
    while (width / (sampleSize * 2) >= MAX_DECODE_DIM && height / (sampleSize * 2) >= MAX_DECODE_DIM) {
      sampleSize *= 2
    }
    val decodeOptions = BitmapFactory.Options().apply {
      inSampleSize = sampleSize
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions) ?: return null
    return try {
      val scaled = decoded.scale(DHashCalculator.GRID_WIDTH, DHashCalculator.GRID_HEIGHT)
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
        val grayscale = IntArray(DHashCalculator.GRID_SIZE) { i ->
          val pixel = pixels[i]
          // Standard Rec. 601 integer luma approximation.
          (299 * Color.red(pixel) + 587 * Color.green(pixel) + 114 * Color.blue(pixel)) / 1000
        }
        ImageFingerprint(
          dHash = DHashCalculator.computeDHash(grayscale),
          widthPx = width,
          heightPx = height,
        )
      } finally {
        if (scaled !== decoded) scaled.recycle()
      }
    } finally {
      decoded.recycle()
    }
  }

  private companion object {
    const val MAX_DECODE_DIM = 128
  }
}
