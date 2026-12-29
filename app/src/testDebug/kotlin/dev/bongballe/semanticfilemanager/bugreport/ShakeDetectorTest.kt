package dev.bongballe.semanticfilemanager.bugreport

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShakeDetectorTest {

  @Test
  fun stationaryGravity_neverTriggers() {
    val algorithm = ShakeAlgorithm()
    repeat(10) { i ->
      val triggered = algorithm.onAccelerationSample(
        x = 0f,
        y = 0f,
        z = ShakeAlgorithm.GRAVITY_EARTH,
        timestampMillis = i * 100L,
      )
      assertThat(triggered).isFalse()
    }
  }

  @Test
  fun singleOrDoublePeak_doesNotTrigger() {
    val algorithm = ShakeAlgorithm()
    val peak = ShakeAlgorithm.GRAVITY_EARTH * 2.6f

    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 100L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 250L)).isFalse()
  }

  @Test
  fun threePeaksWithinWindow_triggersOnceAndRespectsCooldown() {
    val algorithm = ShakeAlgorithm()
    val peak = ShakeAlgorithm.GRAVITY_EARTH * 2.6f

    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_000L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_120L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_240L)).isTrue()

    // Within 2000ms cooldown, repeated peaks must not re-trigger.
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_400L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_550L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_700L)).isFalse()

    // After cooldown expires, a fresh 3-peak sequence triggers again.
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 3_300L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 3_420L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 3_540L)).isTrue()
  }

  @Test
  fun peaksTooCloseTogether_areDebouncedAsSinglePeak() {
    val algorithm = ShakeAlgorithm()
    val peak = ShakeAlgorithm.GRAVITY_EARTH * 2.8f

    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_000L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_020L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_040L)).isFalse()
  }

  @Test
  fun expiredWindowAndReset_clearPartialPeaks() {
    val algorithm = ShakeAlgorithm()
    val peak = ShakeAlgorithm.GRAVITY_EARTH * 2.6f

    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_000L)).isFalse()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 1_120L)).isFalse()
    // Gap > 700ms window drops older peaks.
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 2_000L)).isFalse()

    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 2_120L)).isFalse()
    algorithm.reset()
    assertThat(algorithm.onAccelerationSample(peak, 0f, 0f, timestampMillis = 2_240L)).isFalse()
  }
}
