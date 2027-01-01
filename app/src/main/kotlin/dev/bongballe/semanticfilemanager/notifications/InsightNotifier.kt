package dev.bongballe.semanticfilemanager.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.buildAddToCalendarIntent
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.InsightId
import dev.bongballe.semanticfilemanager.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class InsightNotifier(
  private val context: Context,
  private val searchRepository: SearchRepository,
  private val insightRepository: InsightRepository,
  private val dossierRepository: DossierRepository,
  private val userPreferencesRepository: UserPreferencesRepository,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
  @WithScope(AppScope::class) private val appScope: CoroutineScope,
) : InsightNotificationPublisher {

  override suspend fun publishNewInsights(nowEpochMillis: Long): Int = withContext(ioContext) {
    if (!hasNotificationPermission()) {
      logcat(LOG_TAG, LogPriority.DEBUG) {
        "Skipping proactive insight notifications: notifications not enabled"
      }
      return@withContext 0
    }

    val insights = insightRepository.observeInsights(includeDismissed = true).first()
    val preferences = userPreferencesRepository.getPreferences()
    val planned = InsightNotificationPlanner.plan(
      insights = insights,
      preferences = preferences,
      nowEpochMillis = nowEpochMillis,
    )
    if (planned.isEmpty()) return@withContext 0

    ensureChannels()
    val manager = NotificationManagerCompat.from(context)
    var posted = 0
    for (plan in planned) {
      val notification = buildNotification(plan)
      postNotification(manager, plan.notificationId, notification)
      for (insightId in plan.insightIds) {
        insightRepository.markNotified(insightId, nowEpochMillis)
      }
      if (plan is PlannedNotification.WeeklyStorageDigest) {
        userPreferencesRepository.setLastStorageDigestNotifiedEpochMillis(nowEpochMillis)
      }
      posted++
    }
    logcat(LOG_TAG, LogPriority.INFO) { "Published proactive insight notifications: count=$posted" }
    posted
  }

  override suspend fun publishIndexingComplete(): Boolean = withContext(ioContext) {
    if (!hasNotificationPermission()) {
      logcat(LOG_TAG, LogPriority.DEBUG) {
        "Skipping indexing complete notification: notifications not enabled"
      }
      return@withContext false
    }

    val searchableCount = searchRepository.observeSearchDiscovery(maxSuggestions = 0).first().totalSearchableCount
    val dossierCount = dossierRepository.observeDossiers().first().size
    ensureChannels()
    val title = if (searchableCount > 0) "Your files are ready to search" else "Indexing complete"
    val body = if (searchableCount > 0) {
      val fileWord = if (searchableCount == 1) "file" else "files"
      if (dossierCount > 0) {
        val collectionWord = if (dossierCount == 1) "collection" else "collections"
        "$searchableCount $fileWord indexed across $dossierCount $collectionWord. " +
          "Open Now to search inside your files."
      } else {
        "$searchableCount $fileWord indexed on-device. Open Now to search inside your PDFs and images."
      }
    } else {
      "Your local files are indexed. Open Now to explore."
    }
    val deepLink = InsightDeepLink(
      target = InsightDeepLinkTarget.NOW,
      notificationId = InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
    )
    val contentPendingIntent = PendingIntent.getActivity(
      context,
      InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
      InsightDeepLinkCodec.createActivityIntent(context, deepLink),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(context, InsightNotificationPlanner.CHANNEL_INDEX_COMPLETE)
      .setSmallIcon(R.drawable.ic_now_filled)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setAutoCancel(true)
      .setContentIntent(contentPendingIntent)
      .build()
    postNotification(
      manager = NotificationManagerCompat.from(context),
      notificationId = InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
      notification = notification,
    )
    logcat(LOG_TAG, LogPriority.INFO) {
      "Published indexing complete notification: searchable=$searchableCount, dossiers=$dossierCount"
    }
    true
  }

  override fun cancelNotification(notificationId: Int) {
    appScope.launch(ioContext) {
      NotificationManagerCompat.from(context).cancel(notificationId)
    }
  }

  override fun cancelNotifications(insightIds: Collection<InsightId>) {
    if (insightIds.isEmpty()) return
    val idsSnapshot = insightIds.toList()
    appScope.launch(ioContext) {
      val manager = NotificationManagerCompat.from(context)
      var cancelBatchedDeadlines = false
      var cancelDuplicateSummaries = false
      for (id in idsSnapshot) {
        manager.cancel(InsightNotificationPlanner.deadlineNotificationId(id))
        manager.cancel(InsightNotificationPlanner.duplicateNotificationId(id))
        if (id.value.startsWith(DEADLINE_ID_PREFIX)) {
          cancelBatchedDeadlines = true
        }
        if (id.value.startsWith(DUPLICATE_ID_PREFIX) || id.value == SAVINGS_GLOBAL_ID) {
          cancelDuplicateSummaries = true
        }
      }
      if (cancelBatchedDeadlines) {
        manager.cancel(InsightNotificationPlanner.BATCHED_DEADLINES_NOTIFICATION_ID)
      }
      if (cancelDuplicateSummaries) {
        manager.cancel(InsightNotificationPlanner.BATCHED_DUPLICATES_NOTIFICATION_ID)
        manager.cancel(InsightNotificationPlanner.WEEKLY_DIGEST_NOTIFICATION_ID)
      }
    }
  }

  private fun hasNotificationPermission(): Boolean {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
  }

  @SuppressLint("MissingPermission")
  private fun postNotification(
    manager: NotificationManagerCompat,
    notificationId: Int,
    notification: Notification,
  ) {
    manager.notify(notificationId, notification)
  }

  private fun ensureChannels() {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val channels = listOf(
      NotificationChannel(
        InsightNotificationPlanner.CHANNEL_DEADLINES,
        "Deadline reminders",
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        description = "Upcoming dates detected in your local documents."
      },
      NotificationChannel(
        InsightNotificationPlanner.CHANNEL_DUPLICATES,
        "Duplicate alerts",
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        description = "Alerts when exact or near-duplicate files are found."
      },
      NotificationChannel(
        InsightNotificationPlanner.CHANNEL_STORAGE_DIGEST,
        "Weekly storage digest",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "Weekly summary of reclaimable storage and untouched large files."
      },
      NotificationChannel(
        InsightNotificationPlanner.CHANNEL_INDEX_COMPLETE,
        "Indexing updates",
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        description = "Lets you know when document indexing finishes."
      },
    )
    manager.createNotificationChannels(channels)
  }

  private fun buildNotification(plan: PlannedNotification): Notification {
    val deepLink = when (plan) {
      is PlannedNotification.SingleDeadline -> InsightDeepLink(
        target = InsightDeepLinkTarget.NOW,
        insightId = plan.insightId.value,
        notificationId = plan.notificationId,
      )
      is PlannedNotification.BatchedDeadlines -> InsightDeepLink(
        target = InsightDeepLinkTarget.NOW,
        notificationId = plan.notificationId,
      )
      is PlannedNotification.SingleDuplicate -> InsightDeepLink(
        target = InsightDeepLinkTarget.CLEANUP,
        insightId = plan.insightId.value,
        notificationId = plan.notificationId,
      )
      is PlannedNotification.BatchedDuplicates,
      is PlannedNotification.WeeklyStorageDigest,
      -> InsightDeepLink(
        target = InsightDeepLinkTarget.CLEANUP,
        notificationId = plan.notificationId,
      )
    }

    val contentPendingIntent = PendingIntent.getActivity(
      context,
      plan.notificationId,
      InsightDeepLinkCodec.createActivityIntent(context, deepLink),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val builder = NotificationCompat.Builder(context, plan.channelId)
      .setSmallIcon(R.drawable.ic_now_filled)
      .setContentTitle(plan.title)
      .setContentText(plan.body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(plan.body))
      .setAutoCancel(true)
      .setContentIntent(contentPendingIntent)

    when (plan) {
      is PlannedNotification.SingleDeadline -> {
        builder.setDeleteIntent(createDismissPendingIntent(plan.notificationId, listOf(plan.insightId)))
        val hasValidDate = buildAddToCalendarIntent(
          title = plan.calendarTitle,
          dueDateIso = plan.dueDateIso,
          isActivityContext = false,
          description = plan.calendarDescription,
        ) != null
        if (hasValidDate) {
          val calendarDeepLink = InsightDeepLink(
            target = InsightDeepLinkTarget.ADD_DEADLINE_TO_CALENDAR,
            insightId = plan.insightId.value,
            notificationId = plan.notificationId,
            calendarTitle = plan.calendarTitle,
            calendarDueDateIso = plan.dueDateIso,
            calendarDescription = plan.calendarDescription,
          )
          val actionPendingIntent = PendingIntent.getActivity(
            context,
            plan.notificationId + ACTION_REQUEST_CODE_OFFSET,
            InsightDeepLinkCodec.createActivityIntent(context, calendarDeepLink),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
          builder.addAction(0, "Add to calendar", actionPendingIntent)
        }
      }
      is PlannedNotification.BatchedDeadlines -> Unit
      is PlannedNotification.SingleDuplicate -> {
        builder.setDeleteIntent(createDismissPendingIntent(plan.notificationId, listOf(plan.insightId)))
      }
      is PlannedNotification.BatchedDuplicates,
      is PlannedNotification.WeeklyStorageDigest,
      -> Unit
    }

    return builder.build()
  }

  private fun createDismissPendingIntent(
    notificationId: Int,
    insightIds: List<InsightId>,
  ): PendingIntent = PendingIntent.getBroadcast(
    context,
    notificationId + DISMISS_REQUEST_CODE_OFFSET,
    InsightDeepLinkCodec.createDismissBroadcastIntent(context, insightIds),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
  )

  private companion object {
    const val LOG_TAG = "InsightNotifier"
    const val DEADLINE_ID_PREFIX = "deadline:"
    const val DUPLICATE_ID_PREFIX = "dup:"
    const val SAVINGS_GLOBAL_ID = "savings:global"
    const val ACTION_REQUEST_CODE_OFFSET = 100_000
    const val DISMISS_REQUEST_CODE_OFFSET = 200_000
  }
}
