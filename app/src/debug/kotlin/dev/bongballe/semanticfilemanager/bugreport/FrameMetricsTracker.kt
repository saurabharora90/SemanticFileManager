package dev.bongballe.semanticfilemanager.bugreport

import android.os.Debug
import android.view.FrameMetrics
import java.util.Locale
import kotlin.math.ceil
import logcat.LogPriority
import logcat.logcat

/**
 * Thread-safe bounded rolling frame metrics tracker for debug builds. Records per-frame main-thread
 * delay, UI, RenderThread, and GPU stage timings from [FrameMetrics] plus per-route jank counters
 * so shake-to-report bug reports include actionable rendering telemetry without adding any runtime
 * dependencies.
 */
internal class FrameMetricsTracker(
  private val windowSize: Int = DEFAULT_WINDOW_SIZE,
  private val clockMillis: () -> Long = System::currentTimeMillis,
  private val heapStatsProvider: () -> HeapStats = ::readCurrentHeapStats,
  private val onSevereFrameLog: (String) -> Unit = { message ->
    logcat(LOG_TAG, LogPriority.WARN) { message }
  },
) {
  init {
    require(windowSize > 0) { "windowSize must be positive (got $windowSize)." }
  }

  private val lock = Any()
  private val totalNsWindow = LongArray(windowSize)
  private val delayNsWindow = LongArray(windowSize)
  private val uiNsWindow = LongArray(windowSize)
  private val rtNsWindow = LongArray(windowSize)
  private val gpuNsWindow = LongArray(windowSize)
  private var writeIndex = 0
  private var windowCount = 0

  private var totalFrames = 0L
  private var jankyFrames = 0L
  private var severeFrames = 0L
  private var frozenFrames = 0L
  private var totalDroppedFrames = 0L
  private var lastWarnLogMillis = Long.MIN_VALUE
  private val routeStats = LinkedHashMap<String, MutableRouteStats>()

  fun recordFrameMetrics(
    frameMetrics: FrameMetrics,
    droppedFrames: Int,
    route: String?,
  ) {
    val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
    if (totalNs <= 0L) return
    val deadlineNs = frameMetrics.getMetric(FrameMetrics.DEADLINE)
    val delayNs = frameMetrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION).coerceAtLeast(0L)
    val uiNs =
      frameMetrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION).coerceAtLeast(0L) +
        frameMetrics.getMetric(FrameMetrics.ANIMATION_DURATION).coerceAtLeast(0L) +
        frameMetrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION).coerceAtLeast(0L) +
        frameMetrics.getMetric(FrameMetrics.DRAW_DURATION).coerceAtLeast(0L)
    val rtNs =
      frameMetrics.getMetric(FrameMetrics.SYNC_DURATION).coerceAtLeast(0L) +
        frameMetrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION).coerceAtLeast(0L) +
        frameMetrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION).coerceAtLeast(0L)
    val gpuNs = frameMetrics.getMetric(FrameMetrics.GPU_DURATION).coerceAtLeast(0L)

    recordSample(
      totalNs = totalNs,
      deadlineNs = deadlineNs,
      uiNs = uiNs,
      rtNs = rtNs,
      droppedFrames = droppedFrames,
      route = route,
      delayNs = delayNs,
      gpuNs = gpuNs,
      nowMillis = clockMillis(),
    )
  }

  fun recordSample(
    totalNs: Long,
    deadlineNs: Long,
    uiNs: Long,
    rtNs: Long,
    droppedFrames: Int,
    route: String?,
    delayNs: Long = 0L,
    gpuNs: Long = 0L,
    nowMillis: Long = clockMillis(),
  ) {
    if (totalNs <= 0L) return
    val safeDelayNs = delayNs.coerceAtLeast(0L)
    val safeUiNs = uiNs.coerceAtLeast(0L)
    val safeRtNs = rtNs.coerceAtLeast(0L)
    val safeGpuNs = gpuNs.coerceAtLeast(0L)
    val safeDropped = droppedFrames.coerceAtLeast(0)
    val isJanky = deadlineNs > 0L && totalNs > deadlineNs
    val isSevere = totalNs > SEVERE_FRAME_NS
    val isFrozen = totalNs >= FROZEN_FRAME_NS
    val routeKey = route?.takeIf { it.isNotBlank() } ?: UNKNOWN_ROUTE

    var warnMessage: String? = null
    synchronized(lock) {
      totalNsWindow[writeIndex] = totalNs
      delayNsWindow[writeIndex] = safeDelayNs
      uiNsWindow[writeIndex] = safeUiNs
      rtNsWindow[writeIndex] = safeRtNs
      gpuNsWindow[writeIndex] = safeGpuNs
      writeIndex = (writeIndex + 1) % windowSize
      if (windowCount < windowSize) windowCount++

      totalFrames++
      if (isJanky) jankyFrames++
      if (isSevere) severeFrames++
      if (isFrozen) frozenFrames++
      totalDroppedFrames += safeDropped

      val stats = routeStats.getOrPut(routeKey) { MutableRouteStats() }
      stats.totalFrames++
      if (isJanky) stats.jankyFrames++
      if (isSevere) stats.severeFrames++
      stats.droppedFrames += safeDropped
      if (totalNs > stats.maxTotalNs) stats.maxTotalNs = totalNs

      if (isSevere && (lastWarnLogMillis == Long.MIN_VALUE || nowMillis - lastWarnLogMillis >= WARN_LOG_INTERVAL_MS)) {
        lastWarnLogMillis = nowMillis
        warnMessage = "Severe frame on $routeKey: total=${formatMs(totalNs)}ms, " +
          "delay=${formatMs(safeDelayNs)}ms, ui=${formatMs(safeUiNs)}ms, rt=${formatMs(safeRtNs)}ms, " +
          "gpu=${formatMs(safeGpuNs)}ms, deadline=${formatMs(deadlineNs.coerceAtLeast(0L))}ms, dropped=$safeDropped"
      }
    }
    if (warnMessage != null) {
      onSevereFrameLog(warnMessage)
    }
  }

  fun formatSummary(): String {
    val snapshot = synchronized(lock) {
      val count = windowCount
      val totals = LongArray(count)
      val delays = LongArray(count)
      val uis = LongArray(count)
      val rts = LongArray(count)
      val gpus = LongArray(count)
      for (i in 0 until count) {
        totals[i] = totalNsWindow[i]
        delays[i] = delayNsWindow[i]
        uis[i] = uiNsWindow[i]
        rts[i] = rtNsWindow[i]
        gpus[i] = gpuNsWindow[i]
      }
      val routes = routeStats.entries.map { (name, stats) ->
        RouteSnapshot(
          name = name,
          totalFrames = stats.totalFrames,
          jankyFrames = stats.jankyFrames,
          severeFrames = stats.severeFrames,
          droppedFrames = stats.droppedFrames,
          maxTotalNs = stats.maxTotalNs,
        )
      }
      TrackerSnapshot(
        totalFrames = totalFrames,
        jankyFrames = jankyFrames,
        severeFrames = severeFrames,
        frozenFrames = frozenFrames,
        droppedFrames = totalDroppedFrames,
        totals = totals,
        delays = delays,
        uis = uis,
        rts = rts,
        gpus = gpus,
        routes = routes,
      )
    }
    val heap = heapStatsProvider()

    return buildString {
      if (snapshot.totalFrames == 0L) {
        appendLine("Frames: 0 recorded")
      } else {
        val jankPct = snapshot.jankyFrames * 100.0 / snapshot.totalFrames
        appendLine(
          "Frames: total=${snapshot.totalFrames}, janky=${snapshot.jankyFrames} " +
            "(${String.format(Locale.US, "%.1f", jankPct)}%), severe(>50ms)=${snapshot.severeFrames}, " +
            "frozen(>=700ms)=${snapshot.frozenFrames}, dropped=${snapshot.droppedFrames}",
        )
        snapshot.totals.sort()
        snapshot.delays.sort()
        snapshot.uis.sort()
        snapshot.rts.sort()
        snapshot.gpus.sort()
        appendLine(
          "Recent window (${snapshot.totals.size} frames) totalMs: " +
            formatPercentiles(snapshot.totals),
        )
        appendLine(
          "Recent window (${snapshot.delays.size} frames) delayMs: " +
            formatPercentiles(snapshot.delays),
        )
        appendLine(
          "Recent window (${snapshot.uis.size} frames) uiMs: " +
            formatPercentiles(snapshot.uis),
        )
        appendLine(
          "Recent window (${snapshot.rts.size} frames) rtMs: " +
            formatPercentiles(snapshot.rts),
        )
        appendLine(
          "Recent window (${snapshot.gpus.size} frames) gpuMs: " +
            formatPercentiles(snapshot.gpus),
        )
        val sortedRoutes = snapshot.routes.sortedWith(
          compareByDescending<RouteSnapshot> { it.jankyFrames }
            .thenByDescending { it.totalFrames },
        )
        appendLine("By route:")
        for (route in sortedRoutes) {
          val routeJankPct = if (route.totalFrames > 0L) route.jankyFrames * 100.0 / route.totalFrames else 0.0
          appendLine(
            "  ${route.name}: total=${route.totalFrames}, janky=${route.jankyFrames} " +
              "(${String.format(Locale.US, "%.1f", routeJankPct)}%), severe=${route.severeFrames}, " +
              "dropped=${route.droppedFrames}, max=${formatMs(route.maxTotalNs)}ms",
          )
        }
      }
      append(
        "Memory: jvmHeap=${heap.jvmUsedMb}/${heap.jvmMaxMb} MB, nativeHeap=${heap.nativeAllocatedMb} MB",
      )
    }
  }

  private fun formatPercentiles(sortedNs: LongArray): String {
    if (sortedNs.isEmpty()) return "n/a"
    val p50 = percentile(sortedNs, 0.50)
    val p90 = percentile(sortedNs, 0.90)
    val p99 = percentile(sortedNs, 0.99)
    val max = sortedNs.last()
    return "p50=${formatMs(p50)}, p90=${formatMs(p90)}, p99=${formatMs(p99)}, max=${formatMs(max)}"
  }

  private fun percentile(sorted: LongArray, p: Double): Long {
    val rank = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
    return sorted[rank - 1]
  }

  private fun formatMs(ns: Long): String = String.format(Locale.US, "%.1f", ns / 1_000_000.0)

  internal data class HeapStats(val jvmUsedMb: Long, val jvmMaxMb: Long, val nativeAllocatedMb: Long)

  private data class MutableRouteStats(
    var totalFrames: Long = 0L,
    var jankyFrames: Long = 0L,
    var severeFrames: Long = 0L,
    var droppedFrames: Long = 0L,
    var maxTotalNs: Long = 0L,
  )

  private data class RouteSnapshot(
    val name: String,
    val totalFrames: Long,
    val jankyFrames: Long,
    val severeFrames: Long,
    val droppedFrames: Long,
    val maxTotalNs: Long,
  )

  private class TrackerSnapshot(
    val totalFrames: Long,
    val jankyFrames: Long,
    val severeFrames: Long,
    val frozenFrames: Long,
    val droppedFrames: Long,
    val totals: LongArray,
    val delays: LongArray,
    val uis: LongArray,
    val rts: LongArray,
    val gpus: LongArray,
    val routes: List<RouteSnapshot>,
  )

  companion object {
    const val DEFAULT_WINDOW_SIZE = 300
    const val SEVERE_FRAME_NS = 50_000_000L
    const val FROZEN_FRAME_NS = 700_000_000L
    const val WARN_LOG_INTERVAL_MS = 2_000L
    private const val UNKNOWN_ROUTE = "unknown"
    private const val LOG_TAG = "FramePerf"

    private fun readCurrentHeapStats(): HeapStats {
      val runtime = Runtime.getRuntime()
      val usedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
      val maxBytes = runtime.maxMemory().coerceAtLeast(0L)
      val nativeBytes = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)
      val mb = 1024L * 1024L
      return HeapStats(
        jvmUsedMb = usedBytes / mb,
        jvmMaxMb = maxBytes / mb,
        nativeAllocatedMb = nativeBytes / mb,
      )
    }
  }
}
