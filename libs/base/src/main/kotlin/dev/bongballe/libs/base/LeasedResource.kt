package dev.bongballe.libs.base

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job

/**
 * Coordinates safe concurrent access and teardown for a closeable resource (such as an on-device
 * ML Kit model client). Calling [close] cancels active leases via a close signal and waits until
 * every active lease exits before invoking `closeQuietly()` on [resource].
 */
class LeasedResource<T : AutoCloseable>(val resource: T, private val closedMessage: String = "Resource was closed.") {
  private val closeSignal = Job()
  private val drainJob = SupervisorJob()

  init {
    drainJob.invokeOnCompletion { resource.closeQuietly() }
  }

  suspend fun <R> withLease(
    onClosed: (CancellationException) -> Nothing,
    block: suspend (T) -> R,
  ): R {
    val lease = Job(parent = drainJob)
    return try {
      coroutineContext.ensureActive()
      if (closeSignal.isCancelled) {
        onClosed(CancellationException(closedMessage))
      }
      coroutineScope {
        val scopeJob = coroutineContext.job
        val closeHandle = closeSignal.invokeOnCompletion { cause ->
          if (cause != null) {
            scopeJob.cancel(
              cause as? CancellationException ?: CancellationException(closedMessage, cause),
            )
          }
        }
        try {
          ensureActive()
          val result = block(resource)
          ensureActive()
          result
        } finally {
          closeHandle.dispose()
        }
      }
    } catch (ce: CancellationException) {
      if (coroutineContext.isActive && closeSignal.isCancelled) {
        onClosed(ce)
      }
      throw ce
    } finally {
      lease.complete()
    }
  }

  fun close() {
    closeSignal.cancel()
    drainJob.complete()
  }
}

/**
 * Truncates [text] to at most [maxChars] UTF-16 code units without splitting a surrogate pair.
 */
fun truncateSurrogateSafe(text: String, maxChars: Int): String {
  if (maxChars <= 0) return ""
  if (text.length <= maxChars) return text
  var end = maxChars
  if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
    end -= 1
  }
  return text.substring(0, end).trimEnd()
}

@Suppress("TooGenericExceptionCaught")
fun AutoCloseable.closeQuietly() {
  try {
    close()
  } catch (_: Throwable) {
    // Best-effort resource cleanup.
  }
}
