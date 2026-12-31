package dev.bongballe.semanticfilemanager.work

import android.os.SystemClock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
class ResumeSyncGate internal constructor(
  private val minBackgroundMillis: Long,
  private val cooldownMillis: Long,
  private val elapsedRealtimeMillis: () -> Long,
) {
  @Inject
  constructor() : this(
    minBackgroundMillis = DEFAULT_MIN_BACKGROUND_MILLIS,
    cooldownMillis = DEFAULT_COOLDOWN_MILLIS,
    elapsedRealtimeMillis = SystemClock::elapsedRealtime,
  )

  private var hasScheduledInitialSync: Boolean = false
  private var lastSyncScheduledElapsedMs: Long? = null
  private var stoppedAtElapsedMs: Long? = null

  fun onStop(isChangingConfigurations: Boolean) {
    if (!isChangingConfigurations) {
      stoppedAtElapsedMs = elapsedRealtimeMillis()
    }
  }

  fun shouldScheduleSyncOnResume(hasAllFilesAccess: Boolean): Boolean {
    if (!hasAllFilesAccess) {
      stoppedAtElapsedMs = null
      hasScheduledInitialSync = false
      return false
    }
    val now = elapsedRealtimeMillis()
    val stoppedAt = stoppedAtElapsedMs
    stoppedAtElapsedMs = null
    if (!hasScheduledInitialSync) {
      hasScheduledInitialSync = true
      lastSyncScheduledElapsedMs = now
      return true
    }
    if (stoppedAt == null) return false
    val backgroundDuration = now - stoppedAt
    val sinceLastSync = lastSyncScheduledElapsedMs?.let { now - it } ?: Long.MAX_VALUE
    if (backgroundDuration >= minBackgroundMillis && sinceLastSync >= cooldownMillis) {
      lastSyncScheduledElapsedMs = now
      return true
    }
    return false
  }

  companion object {
    const val DEFAULT_MIN_BACKGROUND_MILLIS = 60_000L
    const val DEFAULT_COOLDOWN_MILLIS = 60_000L
  }
}
