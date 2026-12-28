package dev.bongballe.semanticfilemanager.bugreport

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import logcat.LogPriority
import logcat.LogcatLogger

/**
 * Thread-safe bounded ring buffer capturing app [logcat] entries in memory so debug bug reports
 * always include recent app logs even if system logcat is truncated or restricted.
 */
internal class InMemoryLogcatLogger(
  private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
  private val maxMessageChars: Int = DEFAULT_MAX_MESSAGE_CHARS,
  private val clockMillis: () -> Long = System::currentTimeMillis,
) : LogcatLogger {

  init {
    require(maxEntries > 0) { "maxEntries must be positive (got $maxEntries)." }
    require(maxMessageChars > 0) { "maxMessageChars must be positive (got $maxMessageChars)." }
  }

  private val lock = Any()
  private val entries = ArrayDeque<Entry>(minOf(maxEntries, 128))

  override fun isLoggable(priority: LogPriority, tag: String): Boolean = true

  override fun log(priority: LogPriority, tag: String, message: String) {
    val sanitizedMessage =
      if (message.length > maxMessageChars) {
        message.take(maxMessageChars) + "...(truncated)"
      } else {
        message
      }
    val entry = Entry(
      timestampMillis = clockMillis(),
      priority = priority,
      tag = tag,
      threadName = Thread.currentThread().name,
      message = sanitizedMessage,
    )
    synchronized(lock) {
      while (entries.size >= maxEntries) {
        entries.removeFirst()
      }
      entries.addLast(entry)
    }
  }

  fun snapshotFormatted(): List<String> {
    val copy = synchronized(lock) { entries.toList() }
    return copy.map { entry ->
      val time = TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(entry.timestampMillis))
      "$time ${entry.priority.shortLabel()}/${entry.tag} [${entry.threadName}]: ${entry.message}"
    }
  }

  private fun LogPriority.shortLabel(): Char = when (this) {
    LogPriority.VERBOSE -> 'V'
    LogPriority.DEBUG -> 'D'
    LogPriority.INFO -> 'I'
    LogPriority.WARN -> 'W'
    LogPriority.ERROR -> 'E'
    LogPriority.ASSERT -> 'A'
  }

  private data class Entry(
    val timestampMillis: Long,
    val priority: LogPriority,
    val tag: String,
    val threadName: String,
    val message: String,
  )

  companion object {
    const val DEFAULT_MAX_ENTRIES = 1_000
    const val DEFAULT_MAX_MESSAGE_CHARS = 4_096
    private val TIMESTAMP_FORMATTER: DateTimeFormatter =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC)
  }
}
