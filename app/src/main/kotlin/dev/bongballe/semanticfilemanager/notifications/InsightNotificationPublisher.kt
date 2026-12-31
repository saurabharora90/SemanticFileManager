package dev.bongballe.semanticfilemanager.notifications

import dev.bongballe.libs.model.InsightId

interface InsightNotificationPublisher {
  suspend fun publishNewInsights(nowEpochMillis: Long = System.currentTimeMillis()): Int
  suspend fun publishIndexingComplete(): Boolean = false
  fun cancelNotification(notificationId: Int)
  fun cancelNotifications(insightIds: Collection<InsightId>)
}

internal object NoOpInsightNotificationPublisher : InsightNotificationPublisher {
  override suspend fun publishNewInsights(nowEpochMillis: Long): Int = 0
  override suspend fun publishIndexingComplete(): Boolean = false
  override fun cancelNotification(notificationId: Int) = Unit
  override fun cancelNotifications(insightIds: Collection<InsightId>) = Unit
}
