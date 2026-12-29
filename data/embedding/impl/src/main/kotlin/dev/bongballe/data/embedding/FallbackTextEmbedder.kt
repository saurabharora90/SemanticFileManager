package dev.bongballe.data.embedding

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Selects the on-device ML Kit GenAI Embeddings backend when available and locks the active
 * delegate during [resolveDescriptor], falling back to [DeterministicHashEmbedder] only at
 * descriptor resolution time.
 *
 * Never silently switches backends mid-batch during [embed]: doing so would mix incompatible
 * vector spaces into the same HNSW index. Transient quota errors ([EmbeddingQuotaExceededException])
 * and inference failures are always propagated with their original cause intact.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TextEmbedder>())
class FallbackTextEmbedder internal constructor(
  private val primary: TextEmbedder,
  private val fallback: TextEmbedder,
) : TextEmbedder,
  AutoCloseable {

  @Inject
  constructor() : this(
    primary = MlKitGenAiEmbedder(),
    fallback = DeterministicHashEmbedder(),
  )

  private val selectionMutex = Mutex()

  @Volatile private var selectedDelegate: TextEmbedder? = null

  @Volatile private var cachedDescriptor: EmbedderDescriptor? = null

  override suspend fun isAvailable(): Boolean = true

  @Suppress("TooGenericExceptionCaught")
  override suspend fun resolveDescriptor(): EmbedderDescriptor {
    cachedDescriptor?.let { return it }
    return selectionMutex.withLock {
      cachedDescriptor?.let { return it }

      val primaryDescriptor = try {
        primary.resolveDescriptor()
      } catch (ce: CancellationException) {
        throw ce
      } catch (qe: EmbeddingQuotaExceededException) {
        throw qe
      } catch (t: Throwable) {
        logcat(LogPriority.WARN) {
          "Primary embedder unavailable, falling back to DeterministicHashEmbedder: ${t.asLog()}"
        }
        null
      }

      if (primaryDescriptor != null) {
        logcat(LogPriority.INFO) {
          "Selected primary embedder: signature=${primaryDescriptor.modelSignature}, " +
            "dimension=${primaryDescriptor.dimension}"
        }
        selectedDelegate = primary
        cachedDescriptor = primaryDescriptor
        primaryDescriptor
      } else {
        val fallbackDescriptor = fallback.resolveDescriptor()
        logcat(LogPriority.INFO) {
          "Selected fallback embedder: signature=${fallbackDescriptor.modelSignature}, " +
            "dimension=${fallbackDescriptor.dimension}"
        }
        selectedDelegate = fallback
        cachedDescriptor = fallbackDescriptor
        fallbackDescriptor
      }
    }
  }

  override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray {
    if (selectedDelegate == null) {
      resolveDescriptor()
    }
    val delegate = checkNotNull(selectedDelegate) { "Embedding delegate was not resolved." }
    return delegate.embed(text, task, title)
  }

  override fun close() {
    (primary as? AutoCloseable)?.closeQuietly()
    (fallback as? AutoCloseable)?.closeQuietly()
  }
}
