package dev.bongballe.data.embedding

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class EmbeddingTest {

  @Test
  fun vectorMath_handlesUnderflowMismatchedDimensionsAndEmptyInput() {
    val tiny = floatArrayOf(1e-25f, 0f, 0f)
    val normalizedTiny = VectorMath.l2Normalize(tiny)
    assertThat(normalizedTiny.none { it.isNaN() }).isTrue()

    assertThrows(IllegalArgumentException::class.java) {
      VectorMath.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f))
    }
    assertThrows(IllegalArgumentException::class.java) {
      VectorMath.meanNormalized(emptyList())
    }
  }
}
