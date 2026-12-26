package dev.bongballe.data.embedding

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.io.Closeable
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Production [TextEmbedder] that prefers on-device EmbeddingGemma ([MlKitGenAiEmbedder] over AICore)
 * and transparently falls back to [DeterministicHashEmbedder] on devices where AICore or GenAI
 * Embeddings is unavailable.
 *
 * Exposes the active delegate's [modelSignature] and [dimension] so `IndexFingerprint` detects
 * backend transitions and triggers a clean re-index.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TextEmbedder>())
@Inject
internal class FallbackTextEmbedder(
  private val primary: MlKitGenAiEmbedder,
  private val fallback: DeterministicHashEmbedder,
) : TextEmbedder,
  Closeable {

  internal constructor(
    primaryEmbedder: TextEmbedder,
    fallbackEmbedder: TextEmbedder,
  ) : this(
    primary = MlKitGenAiEmbedder(),
    fallback = DeterministicHashEmbedder(),
  ) {
    overridePrimary = primaryEmbedder
    overrideFallback = fallbackEmbedder
  }

  private var overridePrimary: TextEmbedder? = null
  private var overrideFallback: TextEmbedder? = null

  private val primaryDelegate: TextEmbedder
    get() = overridePrimary ?: primary

  private val fallbackDelegate: TextEmbedder
    get() = overrideFallback ?: fallback

  private val resolutionMutex = Mutex()

  @Volatile
  private var activeDelegate: TextEmbedder? = null

  override val modelSignature: String
    get() = (activeDelegate ?: fallbackDelegate).modelSignature

  override val dimension: Int
    get() = (activeDelegate ?: fallbackDelegate).dimension

  override suspend fun isAvailable(): Boolean {
    resolveDelegate()
    return true
  }

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
    val delegate = resolveDelegate()
    return try {
      delegate.embed(text, task, title)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      if (delegate === primaryDelegate) {
        activeDelegate = fallbackDelegate
        fallbackDelegate.embed(text, task, title)
      } else {
        error("Fallback text embedder failed.")
      }
    }
  }

  override fun close() {
    primary.close()
  }

  private suspend fun resolveDelegate(): TextEmbedder {
    activeDelegate?.let { return it }
    return resolutionMutex.withLock {
      activeDelegate?.let { return it }
      val primaryReady = try {
        primaryDelegate.isAvailable()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        false
      }
      val chosen = if (primaryReady) primaryDelegate else fallbackDelegate
      activeDelegate = chosen
      chosen
    }
  }
}
