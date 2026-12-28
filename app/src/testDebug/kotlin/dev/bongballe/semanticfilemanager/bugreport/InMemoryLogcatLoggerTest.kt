package dev.bongballe.semanticfilemanager.bugreport

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import logcat.LogPriority
import org.junit.Test

class InMemoryLogcatLoggerTest {

  @Test
  fun log_formatsPriorityTagThreadAndMessage() {
    val logger = InMemoryLogcatLogger(clockMillis = { 1_700_000_000_000L })

    logger.log(LogPriority.WARN, "Indexer", "Skipped unreadable PDF")
    val lines = logger.snapshotFormatted()

    assertThat(lines).hasSize(1)
    assertThat(lines.first()).contains("2023-11-14 22:13:20.000 W/Indexer [")
    assertThat(lines.first()).endsWith("]: Skipped unreadable PDF")
  }

  @Test
  fun log_evictsOldestEntriesAndTruncatesOversizedMessages() {
    var time = 1_000L
    val logger = InMemoryLogcatLogger(
      maxEntries = 3,
      maxMessageChars = 10,
      clockMillis = { time++ },
    )

    logger.log(LogPriority.DEBUG, "Tag", "one")
    logger.log(LogPriority.DEBUG, "Tag", "two")
    logger.log(LogPriority.DEBUG, "Tag", "three")
    logger.log(LogPriority.ERROR, "Tag", "0123456789ABCDEF")

    val lines = logger.snapshotFormatted()
    assertThat(lines).hasSize(3)
    assertThat(lines[0]).endsWith("]: two")
    assertThat(lines[1]).endsWith("]: three")
    assertThat(lines[2]).endsWith("]: 0123456789...(truncated)")
  }

  @Test
  fun log_supportsConcurrentWritersSafely() {
    val logger = InMemoryLogcatLogger(maxEntries = 200)
    val pool = Executors.newFixedThreadPool(4)
    val latch = CountDownLatch(4)

    repeat(4) { threadIdx ->
      pool.submit {
        try {
          repeat(100) { i ->
            logger.log(LogPriority.INFO, "Worker$threadIdx", "event-$i")
          }
        } finally {
          latch.countDown()
        }
      }
    }
    latch.await()
    pool.shutdown()

    assertThat(logger.snapshotFormatted()).hasSize(200)
  }
}
