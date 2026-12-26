package dev.bongballe.libs.testing.evals

import dev.bongballe.data.files.DHashCalculator
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.ImageFingerprinter
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * JVM [ImageFingerprinter] backed by `ImageIO` and `BufferedImage` so JVM evals exercise real
 * PNG/JPEG decoding, resolution extraction, and [DHashCalculator] without Android framework mocks.
 */
class JvmImageFingerprinter : ImageFingerprinter {
  override fun fingerprint(file: File): ImageFingerprint? {
    if (!file.isFile) return null
    val source = ImageIO.read(file) ?: return null
    val scaled = BufferedImage(
      DHashCalculator.GRID_WIDTH,
      DHashCalculator.GRID_HEIGHT,
      BufferedImage.TYPE_INT_RGB,
    )
    val graphics = scaled.createGraphics()
    try {
      graphics.drawImage(
        source.getScaledInstance(
          DHashCalculator.GRID_WIDTH,
          DHashCalculator.GRID_HEIGHT,
          Image.SCALE_SMOOTH,
        ),
        0,
        0,
        null,
      )
    } finally {
      graphics.dispose()
    }

    val grayscale = IntArray(DHashCalculator.GRID_SIZE)
    var index = 0
    for (row in 0 until DHashCalculator.GRID_HEIGHT) {
      for (col in 0 until DHashCalculator.GRID_WIDTH) {
        val rgb = scaled.getRGB(col, row)
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        grayscale[index++] = (299 * r + 587 * g + 114 * b) / 1000
      }
    }
    return ImageFingerprint(
      dHash = DHashCalculator.computeDHash(grayscale),
      widthPx = source.width,
      heightPx = source.height,
    )
  }
}
