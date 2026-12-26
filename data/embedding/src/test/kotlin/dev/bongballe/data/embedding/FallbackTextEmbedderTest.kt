package dev.bongballe.data.embedding

import com.google.common.truth.Truth.assertThat
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Test

class FallbackTextEmbedderTest {

  private class FakeEmbedder(
    override val modelSignature: String,
    override val dimension: Int = 4,
    private val available: Boolean = true,
    private val failOnEmbed: Boolean = false,
    private val vector: FloatArray = floatArrayOf(1f, 0f, 0f, 0f),
  ) : TextEmbedder {
    var embedCalls = 0
      private set

    override suspend fun isAvailable(): Boolean = available

    override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
      embedCalls++
      if (failOnEmbed) error("AICore unavailable")
      return vector.copyOf()
    }
  }

  @Test
  fun fallbackEmbedder_usesPrimaryWhenAvailable(): Unit = runBlocking {
    val primary = FakeEmbedder(
      modelSignature = "embedding_gemma_v2_d256",
      dimension = 4,
      available = true,
      vector = floatArrayOf(0f, 1f, 0f, 0f),
    )
    val fallback = FakeEmbedder(
      modelSignature = "deterministic_hash_v1_4",
      dimension = 4,
      available = true,
      vector = floatArrayOf(1f, 0f, 0f, 0f),
    )
    val embedder = FallbackTextEmbedder(primaryEmbedder = primary, fallbackEmbedder = fallback)

    assertThat(embedder.isAvailable()).isTrue()
    val result = embedder.embed("lease agreement", EmbeddingTask.RETRIEVAL_QUERY)

    assertThat(result).isEqualTo(floatArrayOf(0f, 1f, 0f, 0f))
    assertThat(embedder.modelSignature).isEqualTo("embedding_gemma_v2_d256")
    assertThat(primary.embedCalls).isEqualTo(1)
    assertThat(fallback.embedCalls).isEqualTo(0)
  }

  @Test
  fun fallbackEmbedder_fallsBackWhenPrimaryUnavailableOrFails(): Unit = runBlocking {
    val unavailablePrimary = FakeEmbedder(
      modelSignature = "embedding_gemma_v2_d256",
      available = false,
    )
    val fallback = FakeEmbedder(
      modelSignature = "deterministic_hash_v1_4",
      vector = floatArrayOf(1f, 0f, 0f, 0f),
    )
    val embedder = FallbackTextEmbedder(primaryEmbedder = unavailablePrimary, fallbackEmbedder = fallback)

    val result = embedder.embed("tax return", EmbeddingTask.RETRIEVAL_DOCUMENT, title = "2025 W-2")
    assertThat(result).isEqualTo(floatArrayOf(1f, 0f, 0f, 0f))
    assertThat(embedder.modelSignature).isEqualTo("deterministic_hash_v1_4")
    assertThat(unavailablePrimary.embedCalls).isEqualTo(0)
    assertThat(fallback.embedCalls).isEqualTo(1)

    // Mid-flight failure also degrades cleanly to fallback.
    val failingPrimary = FakeEmbedder(
      modelSignature = "embedding_gemma_v2_d256",
      available = true,
      failOnEmbed = true,
    )
    val runtimeFallback = FallbackTextEmbedder(primaryEmbedder = failingPrimary, fallbackEmbedder = fallback)
    val recovered = runtimeFallback.embed("invoice", EmbeddingTask.SIMILARITY)
    assertThat(recovered).isEqualTo(floatArrayOf(1f, 0f, 0f, 0f))
    assertThat(runtimeFallback.modelSignature).isEqualTo("deterministic_hash_v1_4")
  }

  @Test
  fun mrlDimensionSelection_onlyTruncatesWhenMultipleDimensionsSupported() {
    assertThat(MlKitGenAiEmbedder.chooseMrlDimension(listOf(128, 256, 512, 768), 256)).isEqualTo(256)
    assertThat(MlKitGenAiEmbedder.chooseMrlDimension(listOf(768), 256)).isNull()
    assertThat(MlKitGenAiEmbedder.chooseMrlDimension(listOf(256), 256)).isNull()
    assertThat(MlKitGenAiEmbedder.chooseMrlDimension(emptyList(), 256)).isNull()
    assertThat(MlKitGenAiEmbedder.chooseMrlDimension(listOf(128, 512, 768), 256)).isNull()
  }

  @Test
  fun truncateSurrogateSafe_neverSplitsEmojiSurrogatePairs() {
    val emoji = "\uD83D\uDCC4" // 📄 (2 UTF-16 code units)
    val text = "abc$emoji"
    assertThat(MlKitGenAiEmbedder.truncateSurrogateSafe(text, 4)).isEqualTo("abc")
    assertThat(MlKitGenAiEmbedder.truncateSurrogateSafe(text, 5)).isEqualTo(text)
    assertThat(MlKitGenAiEmbedder.formatSignature("embedding_gemma_v2", 256))
      .isEqualTo("embedding_gemma_v2_d256")
  }

  @Test
  fun busyDelay_prefersExplicitRetryDelayAndBacksOffOnZero() {
    assertThat(MlKitGenAiEmbedder.computeBusyDelayMs(Duration.ofMillis(1500), attempt = 0)).isEqualTo(1500L)
    assertThat(MlKitGenAiEmbedder.computeBusyDelayMs(Duration.ZERO, attempt = 0)).isEqualTo(250L)
    assertThat(MlKitGenAiEmbedder.computeBusyDelayMs(Duration.ZERO, attempt = 1)).isEqualTo(500L)
    assertThat(MlKitGenAiEmbedder.computeBusyDelayMs(Duration.ZERO, attempt = 2)).isEqualTo(1000L)
  }
}
