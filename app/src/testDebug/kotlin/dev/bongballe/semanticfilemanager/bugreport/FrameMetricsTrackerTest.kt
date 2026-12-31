package dev.bongballe.semanticfilemanager.bugreport

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FrameMetricsTrackerTest {

  @Test
  fun recordSample_tracksJankSevereFrozenDroppedPercentilesAndRoutes() {
    val logs = mutableListOf<String>()
    val tracker = FrameMetricsTracker(
      windowSize = 10,
      heapStatsProvider = { FrameMetricsTracker.HeapStats(jvmUsedMb = 42, jvmMaxMb = 256, nativeAllocatedMb = 18) },
      onSevereFrameLog = { logs.add(it) },
    )

    // 2 smooth frames on Now (8ms total, 16.6ms deadline).
    tracker.recordSample(
      totalNs = 8_000_000L,
      deadlineNs = 16_666_666L,
      delayNs = 1_000_000L,
      uiNs = 4_000_000L,
      rtNs = 2_000_000L,
      gpuNs = 1_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 1_000L,
    )
    tracker.recordSample(
      totalNs = 10_000_000L,
      deadlineNs = 16_666_666L,
      delayNs = 1_000_000L,
      uiNs = 5_000_000L,
      rtNs = 3_000_000L,
      gpuNs = 1_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 1_016L,
    )

    // 1 janky non-severe frame on Cleanup (25ms).
    tracker.recordSample(
      totalNs = 25_000_000L,
      deadlineNs = 16_666_666L,
      delayNs = 2_000_000L,
      uiNs = 16_000_000L,
      rtNs = 5_000_000L,
      gpuNs = 2_000_000L,
      droppedFrames = 1,
      route = "Cleanup",
      nowMillis = 1_100L,
    )

    // 2 severe frames inside 2s window (only first should log); first is dominated by main-thread delay.
    tracker.recordSample(
      totalNs = 85_000_000L,
      deadlineNs = 16_666_666L,
      delayNs = 80_000_000L,
      uiNs = 2_000_000L,
      rtNs = 2_000_000L,
      gpuNs = 1_000_000L,
      droppedFrames = 4,
      route = "Cleanup",
      nowMillis = 2_000L,
    )
    tracker.recordSample(
      totalNs = 750_000_000L,
      deadlineNs = 16_666_666L,
      delayNs = 5_000_000L,
      uiNs = 695_000_000L,
      rtNs = 40_000_000L,
      gpuNs = 10_000_000L,
      droppedFrames = 44,
      route = "Cleanup",
      nowMillis = 3_000L,
    )

    // Severe frame after rate-limit interval logs again.
    tracker.recordSample(
      totalNs = 80_000_000L,
      deadlineNs = 16_666_666L,
      delayNs = 4_000_000L,
      uiNs = 51_000_000L,
      rtNs = 19_000_000L,
      gpuNs = 6_000_000L,
      droppedFrames = 4,
      route = "Cleanup",
      nowMillis = 4_500L,
    )

    assertThat(logs).hasSize(2)
    assertThat(logs[0]).contains("Severe frame on Cleanup")
    assertThat(logs[0]).contains("total=85.0ms")
    assertThat(logs[0]).contains("delay=80.0ms")
    assertThat(logs[0]).contains("ui=2.0ms")
    assertThat(logs[0]).contains("rt=2.0ms")
    assertThat(logs[0]).contains("gpu=1.0ms")
    assertThat(logs[1]).contains("total=80.0ms")

    val summary = tracker.formatSummary()
    assertThat(summary).contains("Frames: total=6, janky=4 (66.7%), severe(>50ms)=3, frozen(>=700ms)=1, dropped=53")
    assertThat(summary).contains("Recent window (6 frames) totalMs: p50=25.0, p90=750.0, p99=750.0, max=750.0")
    assertThat(summary).contains("Recent window (6 frames) delayMs: p50=2.0, p90=80.0, p99=80.0, max=80.0")
    assertThat(summary).contains("Recent window (6 frames) uiMs: p50=5.0, p90=695.0, p99=695.0, max=695.0")
    assertThat(summary).contains("Recent window (6 frames) rtMs: p50=3.0, p90=40.0, p99=40.0, max=40.0")
    assertThat(summary).contains("Recent window (6 frames) gpuMs: p50=1.0, p90=10.0, p99=10.0, max=10.0")
    assertThat(summary).contains("Cleanup: total=4, janky=4 (100.0%), severe=3, dropped=53, max=750.0ms")
    assertThat(summary).contains("Now: total=2, janky=0 (0.0%), severe=0, dropped=0, max=10.0ms")
    assertThat(summary).contains("Memory: jvmHeap=42/256 MB, nativeHeap=18 MB")
  }

  @Test
  fun formatSummary_handlesEmptyTrackerAndWindowWrapAround() {
    val emptyTracker = FrameMetricsTracker(
      windowSize = 3,
      heapStatsProvider = { FrameMetricsTracker.HeapStats(jvmUsedMb = 10, jvmMaxMb = 128, nativeAllocatedMb = 5) },
      onSevereFrameLog = {},
    )
    assertThat(emptyTracker.formatSummary()).contains("Frames: 0 recorded")
    assertThat(emptyTracker.formatSummary()).contains("Memory: jvmHeap=10/128 MB, nativeHeap=5 MB")

    // Push 5 frames into a window of size 3 so only last 3 stay in percentile window.
    emptyTracker.recordSample(
      totalNs = 900_000_000L,
      deadlineNs = 16_000_000L,
      uiNs = 800_000_000L,
      rtNs = 100_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 100L,
    )
    emptyTracker.recordSample(
      totalNs = 800_000_000L,
      deadlineNs = 16_000_000L,
      uiNs = 700_000_000L,
      rtNs = 100_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 200L,
    )
    emptyTracker.recordSample(
      totalNs = 10_000_000L,
      deadlineNs = 16_000_000L,
      uiNs = 6_000_000L,
      rtNs = 4_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 300L,
    )
    emptyTracker.recordSample(
      totalNs = 12_000_000L,
      deadlineNs = 16_000_000L,
      uiNs = 8_000_000L,
      rtNs = 4_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 400L,
    )
    emptyTracker.recordSample(
      totalNs = 14_000_000L,
      deadlineNs = 16_000_000L,
      uiNs = 9_000_000L,
      rtNs = 5_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 500L,
    )

    val summary = emptyTracker.formatSummary()
    assertThat(summary).contains("Frames: total=5, janky=2 (40.0%)")
    assertThat(summary).contains("Recent window (3 frames) totalMs: p50=12.0, p90=14.0, p99=14.0, max=14.0")
  }
}
