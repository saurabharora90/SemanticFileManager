package dev.bongballe.semanticfilemanager.notifications

import dev.bongballe.data.index.InsightRepository
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.logcat

@SingleIn(AppScope::class)
@Inject
class InsightDismissHandler(
  private val insightRepository: InsightRepository,
  @WithScope(AppScope::class) private val appScope: CoroutineScope,
) {
  fun handleSwipeDismiss(insightIds: List<InsightId>, onComplete: () -> Unit = {}) {
    if (insightIds.isEmpty()) {
      onComplete()
      return
    }
    appScope.launch {
      try {
        for (id in insightIds) {
          insightRepository.updateStatus(id, InsightStatus.DISMISSED)
        }
        logcat(LOG_TAG, LogPriority.INFO) {
          "Synced swipe-dismissed insights: count=${insightIds.size}"
        }
      } finally {
        onComplete()
      }
    }
  }

  fun markDone(insightId: InsightId) {
    appScope.launch {
      insightRepository.updateStatus(insightId, InsightStatus.DONE)
      logcat(LOG_TAG, LogPriority.INFO) {
        "Marked insight done from notification action: id=${insightId.value}"
      }
    }
  }

  private companion object {
    const val LOG_TAG = "InsightDismissHandler"
  }
}
