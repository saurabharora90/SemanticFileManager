package dev.bongballe.semanticfilemanager.notifications

import android.content.Context
import android.content.Intent
import dev.bongballe.libs.model.InsightId
import dev.bongballe.semanticfilemanager.MainActivity

enum class InsightDeepLinkTarget {
  NOW,
  CLEANUP,
  ADD_DEADLINE_TO_CALENDAR,
}

data class InsightDeepLink(
  val target: InsightDeepLinkTarget,
  val insightId: String? = null,
  val notificationId: Int? = null,
  val calendarTitle: String? = null,
  val calendarDueDateIso: String? = null,
  val calendarDescription: String? = null,
)

object InsightDeepLinkCodec {
  const val EXTRA_TARGET = "dev.bongballe.semanticfilemanager.extra.INSIGHT_TARGET"
  const val EXTRA_INSIGHT_ID = "dev.bongballe.semanticfilemanager.extra.INSIGHT_ID"
  const val EXTRA_NOTIFICATION_ID = "dev.bongballe.semanticfilemanager.extra.NOTIFICATION_ID"
  const val EXTRA_CALENDAR_TITLE = "dev.bongballe.semanticfilemanager.extra.CALENDAR_TITLE"
  const val EXTRA_CALENDAR_DUE_DATE_ISO = "dev.bongballe.semanticfilemanager.extra.CALENDAR_DUE_DATE_ISO"
  const val EXTRA_CALENDAR_DESCRIPTION = "dev.bongballe.semanticfilemanager.extra.CALENDAR_DESCRIPTION"
  const val ACTION_DISMISS_INSIGHTS = "dev.bongballe.semanticfilemanager.action.DISMISS_INSIGHTS"
  const val EXTRA_DISMISS_INSIGHT_IDS = "dev.bongballe.semanticfilemanager.extra.DISMISS_INSIGHT_IDS"

  fun createActivityIntent(context: Context, deepLink: InsightDeepLink): Intent =
    Intent(context, MainActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      putExtra(EXTRA_TARGET, deepLink.target.name)
      deepLink.insightId?.let { putExtra(EXTRA_INSIGHT_ID, it) }
      deepLink.notificationId?.let { putExtra(EXTRA_NOTIFICATION_ID, it) }
      deepLink.calendarTitle?.let { putExtra(EXTRA_CALENDAR_TITLE, it) }
      deepLink.calendarDueDateIso?.let { putExtra(EXTRA_CALENDAR_DUE_DATE_ISO, it) }
      deepLink.calendarDescription?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_CALENDAR_DESCRIPTION, it) }
    }

  fun fromIntent(intent: Intent?): InsightDeepLink? {
    if (intent == null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
      return null
    }
    val rawTarget = intent.getStringExtra(EXTRA_TARGET) ?: return null
    val target = InsightDeepLinkTarget.entries.firstOrNull { it.name == rawTarget } ?: return null
    val insightId = intent.getStringExtra(EXTRA_INSIGHT_ID)?.takeIf { it.isNotBlank() }
    val notificationId = if (intent.hasExtra(EXTRA_NOTIFICATION_ID)) {
      intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
    } else {
      null
    }
    val calendarTitle = intent.getStringExtra(EXTRA_CALENDAR_TITLE)?.takeIf { it.isNotBlank() }
    val calendarDueDateIso = intent.getStringExtra(EXTRA_CALENDAR_DUE_DATE_ISO)?.takeIf { it.isNotBlank() }
    val calendarDescription = intent.getStringExtra(EXTRA_CALENDAR_DESCRIPTION)?.takeIf { it.isNotBlank() }
    return InsightDeepLink(
      target = target,
      insightId = insightId,
      notificationId = notificationId,
      calendarTitle = calendarTitle,
      calendarDueDateIso = calendarDueDateIso,
      calendarDescription = calendarDescription,
    )
  }

  fun clearExtras(intent: Intent?) {
    intent?.removeExtra(EXTRA_TARGET)
    intent?.removeExtra(EXTRA_INSIGHT_ID)
    intent?.removeExtra(EXTRA_NOTIFICATION_ID)
    intent?.removeExtra(EXTRA_CALENDAR_TITLE)
    intent?.removeExtra(EXTRA_CALENDAR_DUE_DATE_ISO)
    intent?.removeExtra(EXTRA_CALENDAR_DESCRIPTION)
  }

  fun createDismissBroadcastIntent(context: Context, insightIds: List<InsightId>): Intent =
    Intent(context, InsightDismissReceiver::class.java).apply {
      action = ACTION_DISMISS_INSIGHTS
      putStringArrayListExtra(EXTRA_DISMISS_INSIGHT_IDS, ArrayList(insightIds.map { it.value }))
    }

  fun parseDismissInsightIds(intent: Intent?): List<InsightId> {
    if (intent?.action != ACTION_DISMISS_INSIGHTS) return emptyList()
    return intent.getStringArrayListExtra(EXTRA_DISMISS_INSIGHT_IDS)
      .orEmpty()
      .filter { it.isNotBlank() }
      .map { InsightId(it) }
  }
}
