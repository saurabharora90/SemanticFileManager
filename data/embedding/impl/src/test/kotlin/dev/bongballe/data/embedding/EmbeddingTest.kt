package dev.bongballe.data.embedding

import com.google.common.truth.Truth.assertThat
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

class EmbeddingTest {

  private val embedder = DeterministicHashEmbedder()

  @Test
  fun embedder_producesUnitNormalizedDeterministicVectorsWithSemanticOverlap(): Unit = runBlocking {
    val resolution = embedder.resolveDescriptor()
    val descriptor = (resolution as EmbedderResolution.Ready).descriptor
    assertThat(descriptor.dimension).isEqualTo(256)
    assertThat(descriptor.modelSignature).isEqualTo("deterministic_hash_v1_256")

    val lease = embedder.embed("Residential apartment lease agreement monthly rent", EmbeddingTask.RETRIEVAL_DOCUMENT)
    val query = embedder.embed("apartment lease monthly rent", EmbeddingTask.RETRIEVAL_QUERY)
    val unrelated = embedder.embed("sourdough bread flour yeast starter", EmbeddingTask.RETRIEVAL_DOCUMENT)

    assertThat(l2Norm(lease)).isWithin(1e-4f).of(1f)
    assertThat(VectorMath.cosineSimilarity(lease, query))
      .isGreaterThan(VectorMath.cosineSimilarity(unrelated, query))
  }

  @Test
  fun blankAndPunctuationText_returnsValidUnitVectorWithoutNaN(): Unit = runBlocking {
    val blank = embedder.embed("   \n\t ", EmbeddingTask.RETRIEVAL_DOCUMENT)
    val punctuation = embedder.embed("!!! --- ???", EmbeddingTask.RETRIEVAL_QUERY)

    assertThat(l2Norm(blank)).isWithin(1e-4f).of(1f)
    assertThat(l2Norm(punctuation)).isWithin(1e-4f).of(1f)
    assertThat(VectorMath.cosineSimilarity(blank, punctuation).isNaN()).isFalse()
  }

  @Test
  fun titleWeighting_influencesRetrievalDocumentEmbeddings(): Unit = runBlocking {
    val withTitle = embedder.embed(
      text = "Amount due $120 by October 15",
      task = EmbeddingTask.RETRIEVAL_DOCUMENT,
      title = "Electric Utility Bill",
    )
    val withoutTitle = embedder.embed(
      text = "Amount due $120 by October 15",
      task = EmbeddingTask.RETRIEVAL_DOCUMENT,
      title = null,
    )
    val query = embedder.embed("electric utility bill", EmbeddingTask.RETRIEVAL_QUERY)

    assertThat(VectorMath.cosineSimilarity(withTitle, query))
      .isGreaterThan(VectorMath.cosineSimilarity(withoutTitle, query))
  }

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

  private fun l2Norm(vector: FloatArray): Float {
    var sum = 0.0
    for (v in vector) sum += v * v
    return sqrt(sum).toFloat()
  }
}
