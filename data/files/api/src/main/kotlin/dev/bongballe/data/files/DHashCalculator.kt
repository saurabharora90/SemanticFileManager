package dev.bongballe.data.files

import java.io.File

data class ImageFingerprint(val dHash: Long, val widthPx: Int, val heightPx: Int) {
  init {
    require(widthPx >= 1) { "widthPx must be positive (got $widthPx)." }
    require(heightPx >= 1) { "heightPx must be positive (got $heightPx)." }
  }
}

interface ImageFingerprinter {
  fun fingerprint(file: File): ImageFingerprint?
}

/**
 * Pure 64-bit difference hash (dHash) over a 9x8 grayscale grid. Resilient to image scaling,
 * JPEG recompression (e.g., WhatsApp compression), and minor brightness shifts.
 */
object DHashCalculator {
  const val GRID_WIDTH = 9
  const val GRID_HEIGHT = 8
  const val GRID_SIZE = GRID_WIDTH * GRID_HEIGHT

  fun computeFromLumaGrid(luma9x8: IntArray): Long {
    require(luma9x8.size == GRID_SIZE) {
      "Expected $GRID_SIZE luma samples (9x8), got ${luma9x8.size}."
    }
    var hash = 0L
    var bit = 0
    for (row in 0 until GRID_HEIGHT) {
      val rowOffset = row * GRID_WIDTH
      for (col in 0 until GRID_WIDTH - 1) {
        if (luma9x8[rowOffset + col] > luma9x8[rowOffset + col + 1]) {
          hash = hash or (1L shl bit)
        }
        bit++
      }
    }
    return hash
  }

  fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
