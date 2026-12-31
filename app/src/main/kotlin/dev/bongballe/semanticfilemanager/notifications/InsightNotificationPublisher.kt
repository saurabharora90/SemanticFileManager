package dev.bongballe.semanticfilemanager.notifications

import dev.bongballe.libs.model.InsightId

interface InsightNotificationPublisher {
  suspend fun publishNewInsights(nowEpochMillis: Long = System.currentTimeMillis()): Int
  fun cancelNotification(notificationId: Int)
  fun cancelNotifications(insightIds: Collection<InsightId>)
}

internal object NoOpInsightNotificationPublisher : InsightNotificationPublisher {
  override suspend fun publishNewInsights(nowEpochMillis: Long): Int = 0
  override fun cancelNotification(notificationId: Int) = Unit
  override fun cancelNotifications(insightIds: Collection<InsightId>) = Unit
}
