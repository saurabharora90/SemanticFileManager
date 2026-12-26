package dev.bongballe.data.files

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Co-located perceptual image duplicate eval using real [AndroidBitmapImageFingerprinter] on
 * checked-in PNG/JPEG fixtures (different resolutions and JPEG recompression).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageDHashEvalTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val fingerprinter = AndroidBitmapImageFingerprinter()

  @Test
  fun dHash_matchesResizedRecompressedReceiptAndRejectsDifferentImage() {
    val highResFile = copyResource("evals/images/receipt-store-highres.png")
    val lowResFile = copyResource("evals/images/receipt-store-wa-lowres.jpg")
    val boardingPassFile = copyResource("evals/images/boarding-pass-visual.png")

    val highRes = requireNotNull(fingerprinter.fingerprint(highResFile))
    val lowRes = requireNotNull(fingerprinter.fingerprint(lowResFile))
    val boardingPass = requireNotNull(fingerprinter.fingerprint(boardingPassFile))

    assertThat(highRes.widthPx.toLong() * highRes.heightPx.toLong())
      .isGreaterThan(lowRes.widthPx.toLong() * lowRes.heightPx.toLong())

    val duplicateDistance = DHashCalculator.hammingDistance(highRes.dHash, lowRes.dHash)
    val distinctDistance = DHashCalculator.hammingDistance(highRes.dHash, boardingPass.dHash)

    assertThat(duplicateDistance).isAtMost(8)
    assertThat(distinctDistance).isGreaterThan(8)
  }

  private fun copyResource(resourcePath: String): File {
    val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(resourcePath)) {
      "Missing test resource: $resourcePath"
    }
    val outFile = tempFolder.newFile(resourcePath.substringAfterLast('/'))
    stream.use { input -> outFile.outputStream().use { output -> input.copyTo(output) } }
    return outFile
  }
}
