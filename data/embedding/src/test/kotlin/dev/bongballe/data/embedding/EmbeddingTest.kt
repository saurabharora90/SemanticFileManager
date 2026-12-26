package dev.bongballe.data.embedding

import com.google.common.truth.Truth.assertThat
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Test

class EmbeddingTest {

  private val embedder = DeterministicHashEmbedder()

  @Test
  fun vectorMath_normalizesAndComputesCosineSimilarity() {
    val normalized = VectorMath.l2Normalize(floatArrayOf(3f, 4f))
    assertThat(normalized[0]).isWithin(1e-5f).of(0.6f)
    assertThat(normalized[1]).isWithin(1e-5f).of(0.8f)

    assertThat(VectorMath.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f)))
      .isWithin(1e-5f).of(1f)
    assertThat(VectorMath.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)))
      .isWithin(1e-5f).of(0f)
    assertThat(VectorMath.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(-1f, 0f)))
      .isWithin(1e-5f).of(-1f)

    val mean = VectorMath.meanNormalized(listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)))
    val expected = (1.0 / sqrt(2.0)).toFloat()
    assertThat(mean[0]).isWithin(1e-5f).of(expected)
    assertThat(mean[1]).isWithin(1e-5f).of(expected)
  }

  @Test
  fun deterministicHashEmbedder_ranksRelatedTextAboveUnrelatedText(): Unit = runBlocking {
    val query = embedder.embed("monthly rent lease agreement", EmbeddingTask.RETRIEVAL_QUERY)
    val leaseDoc = embedder.embed(
      text = "Monthly rent is due on the first under this residential lease agreement.",
      task = EmbeddingTask.RETRIEVAL_DOCUMENT,
      title = "lease-2026.pdf",
    )
    val recipeDoc = embedder.embed(
      text = "Preheat oven and whisk flour with butter and vanilla extract.",
      task = EmbeddingTask.RETRIEVAL_DOCUMENT,
      title = "cookies.txt",
    )

    assertThat(query).hasLength(embedder.dimension)
    val leaseScore = VectorMath.cosineSimilarity(query, leaseDoc)
    val recipeScore = VectorMath.cosineSimilarity(query, recipeDoc)
    assertThat(leaseScore).isGreaterThan(recipeScore + 0.25f)
  }
}
