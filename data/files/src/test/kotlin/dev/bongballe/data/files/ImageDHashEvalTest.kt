package dev.bongballe.data.files

import com.google.common.truth.Truth.assertThat
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageDHashEvalTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun resizedAndJpegRecompressedImage_matchesOriginalViaDHashWithHigherResolutionIdentified() {
    val highRes = materialize("receipt-store-highres.png")
    val lowResWa = materialize("receipt-store-wa-lowres.jpg")
    val distinct = materialize("boarding-pass-visual.png")

    val highFp = requireNotNull(fingerprintJvm(highRes))
    val lowFp = requireNotNull(fingerprintJvm(lowResWa))
    val distinctFp = requireNotNull(fingerprintJvm(distinct))

    assertThat(highFp.widthPx).isEqualTo(800)
    assertThat(highFp.heightPx).isEqualTo(1000)
    assertThat(lowFp.widthPx).isEqualTo(320)
    assertThat(lowFp.heightPx).isEqualTo(400)
    assertThat(highFp.widthPx.toLong() * highFp.heightPx)
      .isGreaterThan(lowFp.widthPx.toLong() * lowFp.heightPx)

    assertThat(DHashCalculator.hammingDistance(highFp.dHash, lowFp.dHash)).isAtMost(6)
    assertThat(DHashCalculator.hammingDistance(highFp.dHash, distinctFp.dHash)).isGreaterThan(15)
  }

  private fun materialize(fileName: String): File {
    val out = tempFolder.newFile(fileName)
    val stream = requireNotNull(
      javaClass.classLoader?.getResourceAsStream("evals/images/$fileName"),
    ) { "Missing image fixture: evals/images/$fileName" }
    stream.use { input -> out.outputStream().buffered().use { output -> input.copyTo(output) } }
    return out
  }

  private fun fingerprintJvm(file: File): ImageFingerprint? {
    val source = ImageIO.read(file) ?: return null
    val scaled = BufferedImage(
      DHashCalculator.GRID_WIDTH,
      DHashCalculator.GRID_HEIGHT,
      BufferedImage.TYPE_INT_RGB,
    )
    val g = scaled.createGraphics()
    try {
      g.drawImage(
        source.getScaledInstance(DHashCalculator.GRID_WIDTH, DHashCalculator.GRID_HEIGHT, Image.SCALE_SMOOTH),
        0,
        0,
        null,
      )
    } finally {
      g.dispose()
    }
    val grayscale = IntArray(DHashCalculator.GRID_SIZE)
    var i = 0
    for (row in 0 until DHashCalculator.GRID_HEIGHT) {
      for (col in 0 until DHashCalculator.GRID_WIDTH) {
        val rgb = scaled.getRGB(col, row)
        val r = (rgb shr 16) and 0xFF
        val gCh = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        grayscale[i++] = (299 * r + 587 * gCh + 114 * b) / 1000
      }
    }
    return ImageFingerprint(DHashCalculator.computeDHash(grayscale), source.width, source.height)
  }
}
