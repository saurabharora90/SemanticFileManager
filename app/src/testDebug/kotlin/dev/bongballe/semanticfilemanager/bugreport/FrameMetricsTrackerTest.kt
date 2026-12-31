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
      uiNs = 5_000_000L,
      gpuNs = 3_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 1_000L,
    )
    tracker.recordSample(
      totalNs = 10_000_000L,
      deadlineNs = 16_666_666L,
      uiNs = 6_000_000L,
      gpuNs = 4_000_000L,
      droppedFrames = 0,
      route = "Now",
      nowMillis = 1_016L,
    )

    // 1 janky non-severe frame on Cleanup (25ms).
    tracker.recordSample(
      totalNs = 25_000_000L,
      deadlineNs = 16_666_666L,
      uiNs = 18_000_000L,
      gpuNs = 7_000_000L,
      droppedFrames = 1,
      route = "Cleanup",
      nowMillis = 1_100L,
    )

    // 2 severe frames inside 2s window (only first should log).
    tracker.recordSample(
      totalNs = 60_000_000L,
      deadlineNs = 16_666_666L,
      uiNs = 45_000_000L,
      gpuNs = 15_000_000L,
      droppedFrames = 3,
      route = "Cleanup",
      nowMillis = 2_000L,
    )
    tracker.recordSample(
      totalNs = 750_000_000L,
      deadlineNs = 16_666_666L,
      uiNs = 700_000_000L,
      gpuNs = 50_000_000L,
      droppedFrames = 44,
      route = "Cleanup",
      nowMillis = 3_000L,
    )

    // Severe frame after rate-limit interval logs again.
    tracker.recordSample(
      totalNs = 80_000_000L,
      deadlineNs = 16_666_666L,
      uiNs = 55_000_000L,
      gpuNs = 25_000_000L,
      droppedFrames = 4,
      route = "Cleanup",
      nowMillis = 4_500L,
    )

    assertThat(logs).hasSize(2)
    assertThat(logs[0]).contains("Severe frame on Cleanup")
    assertThat(logs[0]).contains("total=60.0ms")
    assertThat(logs[1]).contains("total=80.0ms")

    val summary = tracker.formatSummary()
    assertThat(summary).contains("Frames: total=6, janky=4 (66.7%), severe(>50ms)=3, frozen(>=700ms)=1, dropped=52")
    assertThat(summary).contains("Recent window (6 frames) totalMs: p50=25.0, p90=750.0, p99=750.0, max=750.0")
    assertThat(summary).contains("Recent window (6 frames) uiMs: p50=18.0, p90=700.0, p99=700.0, max=700.0")
    assertThat(summary).contains("Recent window (6 frames) gpuMs: p50=7.0, p90=50.0, p99=50.0, max=50.0")
    assertThat(summary).contains("Cleanup: total=4, janky=4 (100.0%), severe=3, dropped=52, max=750.0ms")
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
    emptyTracker.recordSample(900_000_000L, 16_000_000L, 800_000_000L, 100_000_000L, 0, "Now", 100L)
    emptyTracker.recordSample(800_000_000L, 16_000_000L, 700_000_000L, 100_000_000L, 0, "Now", 200L)
    emptyTracker.recordSample(10_000_000L, 16_000_000L, 6_000_000L, 4_000_000L, 0, "Now", 300L)
    emptyTracker.recordSample(12_000_000L, 16_000_000L, 8_000_000L, 4_000_000L, 0, "Now", 400L)
    emptyTracker.recordSample(14_000_000L, 16_000_000L, 9_000_000L, 5_000_000L, 0, "Now", 500L)

    val summary = emptyTracker.formatSummary()
    assertThat(summary).contains("Frames: total=5, janky=2 (40.0%)")
    assertThat(summary).contains("Recent window (3 frames) totalMs: p50=12.0, p90=14.0, p99=14.0, max=14.0")
  }
}
