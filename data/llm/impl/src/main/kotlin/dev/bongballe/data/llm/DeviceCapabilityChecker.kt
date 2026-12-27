package dev.bongballe.data.llm

import android.app.ActivityManager
import android.content.Context

/**
 * Evaluates whether the device has enough total RAM to run Tier-2 on-device LiteRT-LM models
 * (Gemma 4 E2B). Uses 5.4 GB threshold so 6 GB devices (which typically report 5.5-5.7 GB usable
 * RAM in [ActivityManager.MemoryInfo.totalMem]) qualify.
 */
internal class DeviceCapabilityChecker(private val totalRamBytesProvider: () -> Long) {

  constructor(context: Context) : this(
    totalRamBytesProvider = { queryTotalRamBytes(context) },
  )

  fun isTier2Supported(): Boolean = totalRamBytesProvider() >= MIN_TIER2_RAM_BYTES

  fun totalRamBytes(): Long = totalRamBytesProvider()

  companion object {
    const val MIN_TIER2_RAM_BYTES = 5_400_000_000L

    private fun queryTotalRamBytes(context: Context): Long {
      val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        ?: return 0L
      val info = ActivityManager.MemoryInfo()
      manager.getMemoryInfo(info)
      return info.totalMem
    }
  }
}
