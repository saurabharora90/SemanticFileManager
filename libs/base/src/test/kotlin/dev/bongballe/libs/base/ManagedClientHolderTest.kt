package dev.bongballe.libs.base

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertThrows
import org.junit.Test

class ManagedClientHolderTest {

  private enum class Failure {
    DOWNLOADING,
    DOWNLOADABLE,
    RETRY,
    RACED_CLOSE,
  }

  private class FakeClient(val id: Int) : AutoCloseable {
    val closeCount = AtomicInteger(0)
    override fun close() {
      closeCount.incrementAndGet()
    }
  }

  private fun newHolder(
    shouldRetryFailure: (Boolean, Failure) -> Boolean = { allowDownload, failure ->
      allowDownload && failure == Failure.DOWNLOADABLE
    },
  ): ManagedClientHolder<FakeClient, Failure> = ManagedClientHolder(
    closedMessage = "client closed",
    downloadingFailure = Failure.DOWNLOADING,
    retryFailure = Failure.RETRY,
    racedCloseFailure = Failure.RACED_CLOSE,
    shouldRetryFailure = shouldRetryFailure,
  )

  @Test
  fun acquire_coalescesConcurrentCallersIntoSingleFactoryInvocation(): Unit = runBlocking {
    val holder = newHolder()
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val calls = AtomicInteger(0)

    val first = async(Dispatchers.Default) {
      holder.acquire(allowDownload = true) {
        val id = calls.incrementAndGet()
        started.complete(Unit)
        release.await()
        ManagedClientHolder.FactoryResult.Ready(FakeClient(id))
      }
    }
    started.await()
    val second = async(Dispatchers.Default) {
      holder.acquire(allowDownload = true) {
        ManagedClientHolder.FactoryResult.Ready(FakeClient(calls.incrementAndGet()))
      }
    }
    release.complete(Unit)

    val r1 = first.await() as ManagedClientHolder.AcquireResult.Ready
    val r2 = second.await() as ManagedClientHolder.AcquireResult.Ready
    assertThat(calls.get()).isEqualTo(1)
    assertThat(r1.handle.value).isSameInstanceAs(r2.handle.value)
    holder.close()
  }

  @Test
  fun acquire_nonBlockingCallerDoesNotWaitBehindDownloadAndReportsDownloading(): Unit = runBlocking {
    val holder = newHolder()
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    val download = async(Dispatchers.Default) {
      holder.acquire(allowDownload = true) {
        started.complete(Unit)
        release.await()
        ManagedClientHolder.FactoryResult.Ready(FakeClient(1))
      }
    }
    started.await()
    assertThat(holder.isDownloading()).isTrue()

    val nonBlocking = holder.acquire(allowDownload = false) {
      ManagedClientHolder.FactoryResult.Ready(FakeClient(2))
    }
    assertThat(nonBlocking).isEqualTo(ManagedClientHolder.AcquireResult.Failed(Failure.DOWNLOADING))

    release.complete(Unit)
    val ready = download.await() as ManagedClientHolder.AcquireResult.Ready
    assertThat(ready.handle.value.id).isEqualTo(1)
    assertThat(holder.isDownloading()).isFalse()
    holder.close()
  }

  @Test
  fun acquire_cancellingLeaderWakesWaiterToRetry(): Unit = runBlocking {
    val holder = newHolder()
    val firstStarted = CompletableDeferred<Unit>()
    val firstHold = CompletableDeferred<Unit>()
    val calls = AtomicInteger(0)

    val leader = async(Dispatchers.Default) {
      holder.acquire(allowDownload = true) {
        calls.incrementAndGet()
        firstStarted.complete(Unit)
        firstHold.await()
        ManagedClientHolder.FactoryResult.Ready(FakeClient(1))
      }
    }
    firstStarted.await()

    val waiter = async(Dispatchers.Default) {
      holder.acquire(allowDownload = true) {
        ManagedClientHolder.FactoryResult.Ready(FakeClient(calls.incrementAndGet()))
      }
    }

    leader.cancel()
    val result = withTimeout(5_000L) { waiter.await() } as ManagedClientHolder.AcquireResult.Ready
    assertThat(result.handle.value.id).isEqualTo(2)
    assertThat(calls.get()).isEqualTo(2)
    holder.close()
  }

  @Test
  fun acquire_evictsAndClosesStaleHandleAndAcquiresFreshOne(): Unit = runBlocking {
    val holder = newHolder()
    val firstClient = FakeClient(1)
    val secondClient = FakeClient(2)

    val first = holder.acquire(allowDownload = true) {
      ManagedClientHolder.FactoryResult.Ready(firstClient)
    } as ManagedClientHolder.AcquireResult.Ready
    assertThat(first.handle.value).isSameInstanceAs(firstClient)

    val second = holder.acquire(
      allowDownload = true,
      isStale = { it.value === firstClient },
    ) {
      ManagedClientHolder.FactoryResult.Ready(secondClient)
    } as ManagedClientHolder.AcquireResult.Ready
    assertThat(firstClient.closeCount.get()).isEqualTo(1)
    assertThat(second.handle.value).isSameInstanceAs(secondClient)
    assertThat(secondClient.closeCount.get()).isEqualTo(0)
    holder.close()
    assertThat(secondClient.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun use_evictsOnlyWhenShouldEvictMatchesThrownError(): Unit = runBlocking {
    val holder = newHolder()
    val client = FakeClient(1)
    val handle = (
      holder.acquire(allowDownload = true) {
        ManagedClientHolder.FactoryResult.Ready(client)
      } as ManagedClientHolder.AcquireResult.Ready
      ).handle

    assertThrows(IllegalArgumentException::class.java) {
      runBlocking {
        holder.use(
          handle = handle,
          onClosed = { throw IllegalStateException("closed", it) },
          shouldEvict = { it is IOException },
        ) {
          throw IllegalArgumentException("keep handle")
        }
      }
    }
    assertThat(client.closeCount.get()).isEqualTo(0)
    assertThat(holder.currentHandleOrNull()).isSameInstanceAs(handle)

    assertThrows(IOException::class.java) {
      runBlocking {
        holder.use(
          handle = handle,
          onClosed = { throw IllegalStateException("closed", it) },
          shouldEvict = { it is IOException },
        ) {
          throw IOException("evict handle")
        }
      }
    }
    assertThat(client.closeCount.get()).isEqualTo(1)
    assertThat(holder.currentHandleOrNull()).isNull()
  }

  @Test
  fun close_racingWithAcquireClosesCreatedClientAndWaitsForInFlightLease(): Unit = runBlocking {
    val holder = newHolder()
    val acquireStarted = CompletableDeferred<Unit>()
    val acquireRelease = CompletableDeferred<Unit>()
    val racedClient = FakeClient(1)

    val acquiring = async(Dispatchers.Default) {
      holder.acquire(allowDownload = true) {
        acquireStarted.complete(Unit)
        acquireRelease.await()
        ManagedClientHolder.FactoryResult.Ready(racedClient)
      }
    }
    acquireStarted.await()
    holder.close()
    acquireRelease.complete(Unit)

    assertThat(acquiring.await()).isEqualTo(ManagedClientHolder.AcquireResult.Failed(Failure.RACED_CLOSE))
    assertThat(racedClient.closeCount.get()).isEqualTo(1)
    assertThat(holder.currentHandleOrNull()).isNull()

    val liveClient = FakeClient(2)
    val handle = (
      holder.acquire(allowDownload = true) {
        ManagedClientHolder.FactoryResult.Ready(liveClient)
      } as ManagedClientHolder.AcquireResult.Ready
      ).handle
    val entered = CompletableDeferred<Unit>()
    val releaseUse = CompletableDeferred<Unit>()
    supervisorScope {
      val inUse = async(Dispatchers.Default) {
        holder.use(
          handle = handle,
          onClosed = { ce -> throw IllegalStateException("closed", ce) },
        ) {
          entered.complete(Unit)
          try {
            releaseUse.await()
          } catch (ce: CancellationException) {
            assertThat(liveClient.closeCount.get()).isEqualTo(0)
            throw ce
          }
        }
      }
      entered.await()
      holder.close()
      assertThrows(IllegalStateException::class.java) {
        runBlocking { inUse.await() }
      }
    }
    assertThat(liveClient.closeCount.get()).isEqualTo(1)
  }
}
