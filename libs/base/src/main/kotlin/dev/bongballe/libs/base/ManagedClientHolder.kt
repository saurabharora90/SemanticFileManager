package dev.bongballe.libs.base

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Coordinates single-flight acquisition, concurrent lease-guarded access, centralized error
 * eviction, and drain-on-close teardown for a closeable client resource (such as an AICore ML Kit
 * model handle).
 */
class ManagedClientHolder<T : AutoCloseable, F : Any>(
  private val closedMessage: String,
  private val downloadingFailure: F,
  private val retryFailure: F,
  private val racedCloseFailure: F,
  private val shouldRetryFailure: (allowDownload: Boolean, failure: F) -> Boolean = { _, _ -> false },
) : AutoCloseable {

  class Handle<T : AutoCloseable> internal constructor(val value: T, internal val lease: LeasedResource<T>) {
    internal fun close() {
      lease.close()
    }
  }

  sealed interface FactoryResult<out T : AutoCloseable, out F> {
    data class Ready<T : AutoCloseable>(val value: T) : FactoryResult<T, Nothing>
    data class Failed<F>(val failure: F) : FactoryResult<Nothing, F>
  }

  sealed interface AcquireResult<out T : AutoCloseable, out F> {
    data class Ready<T : AutoCloseable>(val handle: Handle<T>) : AcquireResult<T, Nothing>
    data class Failed<F>(val failure: F) : AcquireResult<Nothing, F>
  }

  private sealed interface State<out T : AutoCloseable, out F> {
    data object Empty : State<Nothing, Nothing>
    data class Acquiring<T : AutoCloseable, F>(
      val allowDownload: Boolean,
      val deferred: CompletableDeferred<AcquireResult<T, F>>,
    ) : State<T, F>
    data class Ready<T : AutoCloseable>(val handle: Handle<T>) : State<T, Nothing>
  }

  private val state = AtomicReference<State<T, F>>(State.Empty)

  fun currentHandleOrNull(): Handle<T>? = (state.get() as? State.Ready)?.handle

  fun isDownloading(): Boolean = (state.get() as? State.Acquiring)?.allowDownload == true

  suspend fun acquire(
    allowDownload: Boolean,
    isStale: suspend (Handle<T>) -> Boolean = { false },
    factory: suspend (allowDownload: Boolean) -> FactoryResult<T, F>,
  ): AcquireResult<T, F> {
    while (true) {
      val current: State<T, F> = state.get()
      when (current) {
        is State.Ready -> {
          if (!isStale(current.handle)) {
            return AcquireResult.Ready(current.handle)
          }
          evict(current.handle)
        }
        is State.Acquiring -> {
          if (!allowDownload && current.allowDownload) {
            return AcquireResult.Failed(downloadingFailure)
          }
          val outcome = current.deferred.await()
          val shouldRetry = outcome is AcquireResult.Failed &&
            (outcome.failure == retryFailure || shouldRetryFailure(allowDownload, outcome.failure))
          if (!shouldRetry) {
            return outcome
          }
        }
        State.Empty -> {
          val acquiring = State.Acquiring<T, F>(
            allowDownload = allowDownload,
            deferred = CompletableDeferred(),
          )
          if (state.compareAndSet(State.Empty, acquiring)) {
            return runAcquisition(acquiring, allowDownload, factory)
          }
        }
      }
    }
  }

  @Suppress("TooGenericExceptionCaught")
  suspend fun <R> use(
    handle: Handle<T>,
    onClosed: (CancellationException) -> Nothing,
    shouldEvict: (Throwable) -> Boolean = { false },
    block: suspend (T) -> R,
  ): R = try {
    handle.lease.withLease(onClosed = onClosed) { value ->
      block(value)
    }
  } catch (ce: CancellationException) {
    throw ce
  } catch (t: Throwable) {
    if (shouldEvict(t)) {
      evict(handle)
    }
    throw t
  }

  fun evict(handle: Handle<T>) {
    val current = state.get()
    if (current is State.Ready && current.handle === handle && state.compareAndSet(current, State.Empty)) {
      handle.close()
    }
  }

  override fun close() {
    val previous: State<T, F> = state.getAndSet(State.Empty)
    if (previous is State.Ready) {
      previous.handle.close()
    }
  }

  private suspend fun runAcquisition(
    acquiring: State.Acquiring<T, F>,
    allowDownload: Boolean,
    factory: suspend (allowDownload: Boolean) -> FactoryResult<T, F>,
  ): AcquireResult<T, F> {
    var published = false
    try {
      val result = factory(allowDownload)
      if (result is FactoryResult.Ready) {
        val handle = Handle(
          value = result.value,
          lease = LeasedResource(result.value, closedMessage),
        )
        return if (state.compareAndSet(acquiring, State.Ready(handle))) {
          published = true
          val ready = AcquireResult.Ready(handle)
          acquiring.deferred.complete(ready)
          ready
        } else {
          handle.close()
          published = true
          val raced = AcquireResult.Failed(racedCloseFailure)
          acquiring.deferred.complete(raced)
          raced
        }
      }
      val failed = AcquireResult.Failed((result as FactoryResult.Failed).failure)
      state.compareAndSet(acquiring, State.Empty)
      published = true
      acquiring.deferred.complete(failed)
      return failed
    } catch (ce: CancellationException) {
      state.compareAndSet(acquiring, State.Empty)
      published = true
      acquiring.deferred.complete(AcquireResult.Failed(retryFailure))
      throw ce
    } finally {
      if (!published) {
        state.compareAndSet(acquiring, State.Empty)
        acquiring.deferred.complete(AcquireResult.Failed(retryFailure))
      }
    }
  }
}
