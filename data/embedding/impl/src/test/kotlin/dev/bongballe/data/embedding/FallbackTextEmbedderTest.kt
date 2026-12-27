package dev.bongballe.data.embedding

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

class FallbackTextEmbedderTest {

  @Test
  fun resolveDescriptor_selectsPrimaryWhenAvailableAndLocksDelegate(): Unit = runBlocking {
    val primaryDescriptor = EmbedderDescriptor(modelSignature = "embedding_gemma_v2", dimension = 256)
    val primaryVector = FloatArray(256).apply { this[0] = 1f }
    val primary = FakeTextEmbedder(
      available = true,
      descriptor = primaryDescriptor,
      onEmbed = { primaryVector },
    )
    val fallback = DeterministicHashEmbedder()
    val embedder = FallbackTextEmbedder(primary = primary, fallback = fallback)

    val resolved = embedder.resolveDescriptor()
    assertThat(resolved).isEqualTo(primaryDescriptor)
    assertThat(embedder.embed("lease renewal", EmbeddingTask.RETRIEVAL_QUERY)).isEqualTo(primaryVector)
    assertThat(primary.embedCount).isEqualTo(1)
  }

  @Test
  fun resolveDescriptor_fallsBackToDeterministicHashWhenPrimaryUnavailable(): Unit = runBlocking {
    val primary = FakeTextEmbedder(
      available = false,
      descriptor = EmbedderDescriptor(modelSignature = "embedding_gemma_v2", dimension = 256),
      onEmbed = { error("Primary should not be called when unavailable") },
    )
    val fallback = DeterministicHashEmbedder()
    val embedder = FallbackTextEmbedder(primary = primary, fallback = fallback)

    val resolved = embedder.resolveDescriptor()
    assertThat(resolved).isEqualTo(fallback.resolveDescriptor())
    val vector = embedder.embed("utility bill", EmbeddingTask.RETRIEVAL_DOCUMENT)
    assertThat(vector.size).isEqualTo(DeterministicHashEmbedder.DEFAULT_DIMENSION)
    assertThat(primary.embedCount).isEqualTo(0)
  }

  @Test
  fun embed_propagatesQuotaExceededInsteadOfSilentlyMixingVectorSpaces(): Unit = runBlocking {
    var failWithQuota = false
    val primary = FakeTextEmbedder(
      available = true,
      descriptor = EmbedderDescriptor(modelSignature = "embedding_gemma_v2", dimension = 256),
      onEmbed = {
        if (failWithQuota) {
          throw EmbeddingQuotaExceededException(
            message = "AICore battery quota exceeded",
            retryDelayMillis = 900_000L,
          )
        }
        FloatArray(256).apply { this[0] = 1f }
      },
    )
    val fallback = FakeTextEmbedder(
      available = true,
      descriptor = EmbedderDescriptor(modelSignature = "deterministic_hash_v1_256", dimension = 256),
      onEmbed = { error("Fallback must never run mid-batch after primary was selected") },
    )
    val embedder = FallbackTextEmbedder(primary = primary, fallback = fallback)

    embedder.resolveDescriptor()
    assertThat(embedder.embed("first chunk", EmbeddingTask.RETRIEVAL_DOCUMENT).size).isEqualTo(256)

    failWithQuota = true
    val thrown = assertThrows(EmbeddingQuotaExceededException::class.java) {
      runBlocking { embedder.embed("second chunk", EmbeddingTask.RETRIEVAL_DOCUMENT) }
    }
    assertThat(thrown.retryDelayMillis).isEqualTo(900_000L)
    assertThat(fallback.embedCount).isEqualTo(0)
  }

  @Test
  fun embed_preservesUnderlyingFailureCauseWithoutSilentFallback(): Unit = runBlocking {
    val rootCause = IllegalStateException("AICore binder disconnected")
    val primary = FakeTextEmbedder(
      available = true,
      descriptor = EmbedderDescriptor(modelSignature = "embedding_gemma_v2", dimension = 256),
      onEmbed = { throw rootCause },
    )
    val fallback = DeterministicHashEmbedder()
    val embedder = FallbackTextEmbedder(primary = primary, fallback = fallback)

    embedder.resolveDescriptor()
    val thrown = assertThrows(IllegalStateException::class.java) {
      runBlocking { embedder.embed("tax return", EmbeddingTask.RETRIEVAL_DOCUMENT) }
    }
    assertThat(thrown).isSameInstanceAs(rootCause)
  }

  @Test
  fun truncateSurrogateSafe_neverSplitsSurrogatePair() {
    val text = "ab\uD83D\uDE00cd" // length 6; high surrogate at index 2, low surrogate at index 3
    assertThat(truncateSurrogateSafe(text, maxChars = 3)).isEqualTo("ab")
    assertThat(truncateSurrogateSafe(text, maxChars = 4)).isEqualTo("ab\uD83D\uDE00")
    assertThat(truncateSurrogateSafe(text, maxChars = 0)).isEmpty()
  }

  @Test
  fun close_closesUnderlyingDelegates() {
    val primary = FakeTextEmbedder(
      available = false,
      descriptor = EmbedderDescriptor("embedding_gemma_v2", 256),
      onEmbed = { FloatArray(256) },
    )
    val fallback = FakeTextEmbedder(
      available = true,
      descriptor = EmbedderDescriptor("fallback_v1", 256),
      onEmbed = { FloatArray(256) },
    )
    val embedder = FallbackTextEmbedder(primary = primary, fallback = fallback)
    embedder.close()

    assertThat(primary.closed).isTrue()
    assertThat(fallback.closed).isTrue()
  }

  private class FakeTextEmbedder(
    private val available: Boolean,
    private val descriptor: EmbedderDescriptor,
    private val onEmbed: (String) -> FloatArray,
  ) : TextEmbedder,
    AutoCloseable {
    var embedCount: Int = 0
      private set
    var closed: Boolean = false
      private set

    override suspend fun isAvailable(): Boolean = available

    override suspend fun resolveDescriptor(): EmbedderDescriptor {
      check(available) { "Fake primary embedder is unavailable." }
      return descriptor
    }

    override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
      embedCount += 1
      return onEmbed(text)
    }

    override fun close() {
      closed = true
    }
  }
}
