package dev.bongballe.libs.base

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.startCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class LeasedResourceTest {

  private class CountingCloseable : AutoCloseable {
    val closeCount = AtomicInteger(0)
    override fun close() {
      closeCount.incrementAndGet()
    }
  }

  @Test
  fun withLease_allowsConcurrentCallersAndClosesOnceAfterAllExit() = runBlocking {
    val resource = CountingCloseable()
    val leased = LeasedResource(resource)
    val gate = CompletableDeferred<Unit>()
    val entered = AtomicInteger(0)

    val results = coroutineScope {
      val jobs = (1..2).map { index ->
        async {
          leased.withLease(onClosed = { throw it }) {
            entered.incrementAndGet()
            gate.await()
            index
          }
        }
      }
      while (entered.get() < 2) {
        kotlinx.coroutines.yield()
      }
      assertThat(resource.closeCount.get()).isEqualTo(0)
      gate.complete(Unit)
      jobs.awaitAll()
    }

    assertThat(results).containsExactly(1, 2)
    assertThat(resource.closeCount.get()).isEqualTo(0)
    leased.close()
    assertThat(resource.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun close_cancelsActiveLeaseAndWaitsUntilUnwoundBeforeClosing() = runBlocking {
    val resource = CountingCloseable()
    val leased = LeasedResource(resource, closedMessage = "closed")
    val started = CompletableDeferred<Unit>()
    val cleanupFinished = CompletableDeferred<Unit>()
    var caughtClosed: Exception? = null

    val job = launch {
      try {
        leased.withLease(
          onClosed = { ce -> throw IllegalStateException("closed-hook", ce) },
        ) {
          started.complete(Unit)
          try {
            CompletableDeferred<Unit>().await()
          } finally {
            assertThat(resource.closeCount.get()).isEqualTo(0)
            cleanupFinished.complete(Unit)
          }
        }
      } catch (e: IllegalStateException) {
        caughtClosed = e
      }
    }

    started.await()
    leased.close()
    cleanupFinished.await()
    job.join()

    assertThat(caughtClosed).hasMessageThat().isEqualTo("closed-hook")
    assertThat(resource.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun withLease_afterCloseInvokesOnClosedWithoutRunningBlock() = runBlocking {
    val resource = CountingCloseable()
    val leased = LeasedResource(resource, closedMessage = "gone")
    leased.close()

    var blockRan = false
    val error = try {
      leased.withLease(onClosed = { ce -> throw IllegalStateException("after-close:${ce.message}") }) {
        blockRan = true
      }
      null
    } catch (e: IllegalStateException) {
      e
    }

    assertThat(blockRan).isFalse()
    assertThat(error).hasMessageThat().isEqualTo("after-close:gone")
    assertThat(resource.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun truncateSurrogateSafe_handlesBoundariesAndEmojiPairs() {
    assertThat(truncateSurrogateSafe("hello", 0)).isEmpty()
    assertThat(truncateSurrogateSafe("hello", 10)).isEqualTo("hello")
    assertThat(truncateSurrogateSafe("hello world", 6)).isEqualTo("hello")
    val emoji = "ab😀cd" // length 6; high surrogate at index 2, low at index 3
    assertThat(truncateSurrogateSafe(emoji, 3)).isEqualTo("ab")
    assertThat(truncateSurrogateSafe(emoji, 4)).isEqualTo("ab😀")
  }

  @Test
  fun withLease_alreadyCancelledCallerPropagatesCancellationEvenWhenClosed() = runBlocking {
    val resource = CountingCloseable()
    val leased = LeasedResource(resource, closedMessage = "gone")
    leased.close()

    var onClosedCalled = false
    val cancelledJob = kotlinx.coroutines.Job().apply {
      cancel(kotlinx.coroutines.CancellationException("caller-cancelled"))
    }
    val outcome = CompletableDeferred<Result<Unit>>()
    val invokeWithLease: suspend () -> Unit = {
      leased.withLease(
        onClosed = { ce ->
          onClosedCalled = true
          throw IllegalStateException("masked", ce)
        },
      ) {
        error("should not run")
      }
    }
    invokeWithLease.startCoroutine(
      completion = kotlin.coroutines.Continuation(cancelledJob + kotlinx.coroutines.Dispatchers.Unconfined) { result ->
        outcome.complete(result)
      },
    )

    assertThat(outcome.await().exceptionOrNull()).isInstanceOf(kotlinx.coroutines.CancellationException::class.java)
    assertThat(onClosedCalled).isFalse()
  }
}
