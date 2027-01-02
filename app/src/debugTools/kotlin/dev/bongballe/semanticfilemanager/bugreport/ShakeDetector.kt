package dev.bongballe.semanticfilemanager.bugreport

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlin.math.sqrt
import logcat.LogPriority
import logcat.logcat

/**
 * Pure JVM-testable accelerometer shake detector requiring [requiredPeaks] samples above
 * [gForceThreshold] separated by at least [minPeakGapMs] within [windowMs], followed by a
 * [cooldownMs] lockout so a single shake triggers once.
 */
internal class ShakeAlgorithm(
  private val gForceThreshold: Float = DEFAULT_G_FORCE_THRESHOLD,
  private val requiredPeaks: Int = DEFAULT_REQUIRED_PEAKS,
  private val windowMs: Long = DEFAULT_WINDOW_MS,
  private val minPeakGapMs: Long = DEFAULT_MIN_PEAK_GAP_MS,
  private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
  private val peakTimestamps = ArrayDeque<Long>()
  private var lastTriggerMillis: Long = NO_TRIGGER

  fun onAccelerationSample(
    x: Float,
    y: Float,
    z: Float,
    timestampMillis: Long,
  ): Boolean {
    if (lastTriggerMillis != NO_TRIGGER && timestampMillis - lastTriggerMillis < cooldownMs) {
      return false
    }

    val gForce = sqrt(x * x + y * y + z * z) / GRAVITY_EARTH
    while (peakTimestamps.isNotEmpty() && timestampMillis - peakTimestamps.first() > windowMs) {
      peakTimestamps.removeFirst()
    }

    val lastPeak = peakTimestamps.lastOrNull()
    if (gForce >= gForceThreshold && (lastPeak == null || timestampMillis - lastPeak >= minPeakGapMs)) {
      peakTimestamps.addLast(timestampMillis)
      if (peakTimestamps.size >= requiredPeaks) {
        peakTimestamps.clear()
        lastTriggerMillis = timestampMillis
        return true
      }
    }
    return false
  }

  fun reset() {
    peakTimestamps.clear()
  }

  companion object {
    const val GRAVITY_EARTH = 9.80665f
    const val DEFAULT_G_FORCE_THRESHOLD = 2.3f
    const val DEFAULT_REQUIRED_PEAKS = 3
    const val DEFAULT_WINDOW_MS = 700L
    const val DEFAULT_MIN_PEAK_GAP_MS = 80L
    const val DEFAULT_COOLDOWN_MS = 2_000L
    private const val NO_TRIGGER = Long.MIN_VALUE
  }
}

internal class ShakeSensorListener(
  context: Context,
  private val onShake: () -> Unit,
  private val algorithm: ShakeAlgorithm = ShakeAlgorithm(),
) : SensorEventListener {

  private val sensorManager = context.getSystemService(SensorManager::class.java)
  private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
  private var registered = false

  fun start() {
    if (registered) return
    val manager = sensorManager
    val sensor = accelerometer
    if (manager == null || sensor == null) {
      logcat(LogPriority.DEBUG, tag = LOG_TAG) {
        "Accelerometer unavailable; shake-to-report disabled on this device"
      }
      return
    }
    registered = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
  }

  fun stop() {
    if (registered) {
      sensorManager?.unregisterListener(this)
      registered = false
    }
    algorithm.reset()
  }

  override fun onSensorChanged(event: SensorEvent) {
    if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3) return
    val nowMs = SystemClock.elapsedRealtime()
    if (algorithm.onAccelerationSample(event.values[0], event.values[1], event.values[2], nowMs)) {
      logcat(LogPriority.INFO, tag = LOG_TAG) { "Shake gesture detected; triggering debug bug report" }
      onShake()
    }
  }

  override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

  private companion object {
    const val LOG_TAG = "ShakeDetector"
  }
}
