package dev.bongballe.semanticfilemanager.work

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ResumeSyncGateTest {

  private var nowMs = 10_000L
  private val gate = ResumeSyncGate(
    minBackgroundMillis = 60_000L,
    cooldownMillis = 60_000L,
    elapsedRealtimeMillis = { nowMs },
  )

  @Test
  fun coldStart_schedulesOnceAndIgnoresResumeWithoutStop() {
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()

    nowMs += 120_000L
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isFalse()
  }

  @Test
  fun permissionGrantedLater_schedulesImmediatelyAfterShortStop() {
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = false)).isFalse()
    gate.onStop(isChangingConfigurations = false)
    nowMs += 2_000L

    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()
  }

  @Test
  fun configChange_doesNotScheduleSyncOnResume() {
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()
    gate.onStop(isChangingConfigurations = true)
    nowMs += 120_000L

    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isFalse()
  }

  @Test
  fun backgroundAndCooldownThresholds_gateSubsequentResumeSyncs() {
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()

    // Short background (< 60s) skips sync.
    gate.onStop(isChangingConfigurations = false)
    nowMs += 30_000L
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isFalse()

    // Long background (>= 60s) schedules sync.
    gate.onStop(isChangingConfigurations = false)
    nowMs += 60_000L
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()

    // Rapid stop/resume within cooldown skips sync even with shorter gate threshold.
    val shortBgGate = ResumeSyncGate(
      minBackgroundMillis = 5_000L,
      cooldownMillis = 60_000L,
      elapsedRealtimeMillis = { nowMs },
    )
    assertThat(shortBgGate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()
    shortBgGate.onStop(isChangingConfigurations = false)
    nowMs += 10_000L
    assertThat(shortBgGate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isFalse()
    shortBgGate.onStop(isChangingConfigurations = false)
    nowMs += 55_000L
    assertThat(shortBgGate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()
  }

  @Test
  fun permissionRevokedThenRegranted_schedulesAgain() {
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = false)).isFalse()

    nowMs += 1_000L
    assertThat(gate.shouldScheduleSyncOnResume(hasAllFilesAccess = true)).isTrue()
  }
}
