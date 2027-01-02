package dev.bongballe.semanticfilemanager.notifications

import android.content.Intent
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.InsightId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class InsightDeepLinkTest {

  @Test
  fun activityIntentRoundTrip_preservesAllFieldsAndClearExtrasRemovesThem() {
    val app = RuntimeEnvironment.getApplication()
    val original = InsightDeepLink(
      target = InsightDeepLinkTarget.ADD_DEADLINE_TO_CALENDAR,
      insightId = "deadline:lease",
      notificationId = 42,
      calendarTitle = "Lease renewal due",
      calendarDueDateIso = "2027-04-01",
      calendarDescription = "Sign updated addendum",
    )

    val intent = InsightDeepLinkCodec.createActivityIntent(app, original)
    assertThat(intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP).isNotEqualTo(0)
    assertThat(intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP).isNotEqualTo(0)
    assertThat(InsightDeepLinkCodec.fromIntent(intent)).isEqualTo(original)

    InsightDeepLinkCodec.clearExtras(intent)
    assertThat(InsightDeepLinkCodec.fromIntent(intent)).isNull()
  }

  @Test
  fun fromIntent_returnsNullWhenLaunchedFromHistoryOrInvalidTarget() {
    val app = RuntimeEnvironment.getApplication()
    val historyIntent = InsightDeepLinkCodec.createActivityIntent(
      app,
      InsightDeepLink(target = InsightDeepLinkTarget.CLEANUP, insightId = "dup:abc"),
    ).apply {
      addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
    }
    assertThat(InsightDeepLinkCodec.fromIntent(historyIntent)).isNull()

    val unknownTargetIntent = Intent().apply {
      putExtra(InsightDeepLinkCodec.EXTRA_TARGET, "DOES_NOT_EXIST")
    }
    assertThat(InsightDeepLinkCodec.fromIntent(unknownTargetIntent)).isNull()
    assertThat(InsightDeepLinkCodec.fromIntent(null)).isNull()
  }

  @Test
  fun dismissBroadcastCodec_roundTripsNonBlankIdsAndIgnoresOtherActions() {
    val app = RuntimeEnvironment.getApplication()
    val idA = InsightId("deadline:a")
    val idB = InsightId("dup:b")

    val intent = InsightDeepLinkCodec.createDismissBroadcastIntent(app, listOf(idA, idB))
    assertThat(InsightDeepLinkCodec.parseDismissInsightIds(intent)).containsExactly(idA, idB).inOrder()

    val rawIntentWithBlank = Intent(InsightDeepLinkCodec.ACTION_DISMISS_INSIGHTS).apply {
      putStringArrayListExtra(
        InsightDeepLinkCodec.EXTRA_DISMISS_INSIGHT_IDS,
        arrayListOf(idA.value, "  ", idB.value),
      )
    }
    assertThat(InsightDeepLinkCodec.parseDismissInsightIds(rawIntentWithBlank)).containsExactly(idA, idB).inOrder()
    assertThat(InsightDeepLinkCodec.parseDismissInsightIds(Intent("other.action"))).isEmpty()
    assertThat(InsightDeepLinkCodec.parseDismissInsightIds(null)).isEmpty()
  }
}
