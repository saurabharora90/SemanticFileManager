package dev.bongballe.semanticfilemanager.notifications

import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.buildAddToCalendarIntent
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.DuplicateGroup
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.semanticfilemanager.SemanticFileManagerApp
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBroadcastPendingResult
import org.robolectric.shadows.ShadowBroadcastReceiver
import org.robolectric.util.ReflectionHelpers
import dev.bongballe.data.testing.fakes.FakeDossierRepository as BaseFakeDossierRepository
import dev.bongballe.data.testing.fakes.FakeInsightRepository as BaseFakeInsightRepository
import dev.bongballe.data.testing.fakes.FakeSearchRepository as BaseFakeSearchRepository
import dev.bongballe.data.testing.fakes.FakeUserPreferencesRepository as BaseFakeUserPreferencesRepository

@RunWith(RobolectricTestRunner::class)
@Config(application = SemanticFileManagerApp::class)
class InsightNotifierAndReceiverTest {

  private lateinit var app: SemanticFileManagerApp
  private lateinit var notificationManager: NotificationManager
  private lateinit var searchRepo: FakeSearchRepository
  private lateinit var insightRepo: FakeInsightRepository
  private lateinit var dossierRepo: FakeDossierRepository
  private lateinit var prefsRepo: FakeUserPreferencesRepository
  private lateinit var testScope: CoroutineScope
  private lateinit var ioDispatches: AtomicInteger
  private lateinit var trackingIoDispatcher: CoroutineDispatcher
  private val today = LocalDate.of(2026, 11, 1)
  private val nowEpochMillis = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

  @Before
  fun setUp() {
    app = RuntimeEnvironment.getApplication() as SemanticFileManagerApp
    notificationManager = app.getSystemService(NotificationManager::class.java)
    searchRepo = FakeSearchRepository()
    insightRepo = FakeInsightRepository()
    dossierRepo = FakeDossierRepository()
    prefsRepo = FakeUserPreferencesRepository()
    ioDispatches = AtomicInteger(0)
    trackingIoDispatcher = object : CoroutineDispatcher() {
      override fun dispatch(context: CoroutineContext, block: Runnable) {
        ioDispatches.incrementAndGet()
        block.run()
      }
    }
    testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }
    shadowOf(notificationManager).setNotificationsEnabled(true)
  }

  @After
  fun tearDown() {
    testScope.cancel()
  }

  @Test
  fun publishNewInsights_createsChannelsPostsExpectedActionsDeepLinksAndDeleteIntents(): Unit = runBlocking {
    val dueDateIso = today.plusDays(4).toString()
    val deadline = Insight.Deadline(
      id = InsightId("deadline:lease"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Documents/Lease.pdf")),
      createdAtEpochMillis = nowEpochMillis,
      title = "Sign lease",
      dueDateIso = dueDateIso,
      contextSnippet = "Sign soon",
    )
    val dupKeep = DocumentMetadata(
      id = DocumentId("Documents/Policy.pdf"),
      displayName = "Policy.pdf",
      type = DocumentType.PDF,
      sizeBytes = 2_000_000L,
      lastModifiedEpochMillis = nowEpochMillis,
    )
    val duplicate = Insight.Duplicate(
      id = InsightId("dup:policy"),
      status = InsightStatus.NEW,
      createdAtEpochMillis = nowEpochMillis,
      group = DuplicateGroup(
        kind = DuplicateKind.EXACT,
        suggestedKeepId = dupKeep.id,
        members = listOf(dupKeep, dupKeep.copy(id = DocumentId("Download/Policy.pdf"))),
      ),
    )
    insightRepo.insightsFlow.value = listOf(deadline, duplicate)

    val notifier = InsightNotifier(
      app,
      searchRepo,
      insightRepo,
      dossierRepo,
      prefsRepo,
      trackingIoDispatcher,
      testScope,
    )
    val posted = notifier.publishNewInsights(nowEpochMillis)
    assertThat(posted).isEqualTo(2)
    assertThat(ioDispatches.get()).isGreaterThan(0)

    val channels = shadowOf(notificationManager).notificationChannels.associateBy { it.id }
    assertThat(channels.keys).containsAtLeast(
      InsightNotificationPlanner.CHANNEL_DEADLINES,
      InsightNotificationPlanner.CHANNEL_DUPLICATES,
      InsightNotificationPlanner.CHANNEL_STORAGE_DIGEST,
    )
    assertThat(channels[InsightNotificationPlanner.CHANNEL_DEADLINES]?.importance)
      .isEqualTo(NotificationManager.IMPORTANCE_DEFAULT)
    assertThat(channels[InsightNotificationPlanner.CHANNEL_DUPLICATES]?.importance)
      .isEqualTo(NotificationManager.IMPORTANCE_DEFAULT)
    assertThat(channels[InsightNotificationPlanner.CHANNEL_STORAGE_DIGEST]?.importance)
      .isEqualTo(NotificationManager.IMPORTANCE_LOW)

    val deadlineNotifId = InsightNotificationPlanner.deadlineNotificationId(deadline.id)
    val deadlineNotif = shadowOf(notificationManager).getNotification(deadlineNotifId)
    assertThat(deadlineNotif.actions).hasLength(1)
    assertThat(deadlineNotif.deleteIntent).isNotNull()
    val deadlineDeepLink = InsightDeepLinkCodec.fromIntent(shadowOf(deadlineNotif.contentIntent).savedIntent)
    assertThat(deadlineDeepLink).isEqualTo(
      InsightDeepLink(InsightDeepLinkTarget.NOW, deadline.id.value, notificationId = deadlineNotifId),
    )
    val calendarActionIntent = shadowOf(deadlineNotif.actions.single().actionIntent).savedIntent
    val calendarActionDeepLink = InsightDeepLinkCodec.fromIntent(calendarActionIntent)
    assertThat(calendarActionDeepLink).isEqualTo(
      InsightDeepLink(
        target = InsightDeepLinkTarget.ADD_DEADLINE_TO_CALENDAR,
        insightId = deadline.id.value,
        notificationId = deadlineNotifId,
        calendarTitle = "Sign lease",
        calendarDueDateIso = dueDateIso,
        calendarDescription = "Sign soon",
      ),
    )
    InsightDeepLinkCodec.clearExtras(calendarActionIntent)
    assertThat(calendarActionIntent.hasExtra(InsightDeepLinkCodec.EXTRA_CALENDAR_DESCRIPTION)).isFalse()

    val dupNotifId = InsightNotificationPlanner.duplicateNotificationId(duplicate.id)
    val dupNotif = shadowOf(notificationManager).getNotification(dupNotifId)
    assertThat(dupNotif.actions).isNull()
    assertThat(dupNotif.deleteIntent).isNotNull()
    val dupDeepLink = InsightDeepLinkCodec.fromIntent(shadowOf(dupNotif.contentIntent).savedIntent)
    assertThat(dupDeepLink).isEqualTo(
      InsightDeepLink(InsightDeepLinkTarget.CLEANUP, duplicate.id.value, notificationId = dupNotifId),
    )

    assertThat(insightRepo.notifiedTimestamps).containsEntry(deadline.id, nowEpochMillis)
    assertThat(insightRepo.notifiedTimestamps).containsEntry(duplicate.id, nowEpochMillis)

    notifier.cancelNotifications(listOf(deadline.id, duplicate.id))
    assertThat(shadowOf(notificationManager).allNotifications).isEmpty()
  }

  @Test
  fun buildAddToCalendarIntent_setsDescriptionOnlyWhenNonBlank() {
    val dueDateIso = today.plusDays(4).toString()
    val withDescription = checkNotNull(
      buildAddToCalendarIntent(
        title = "Pay electric bill",
        dueDateIso = dueDateIso,
        description = "Amount due \$84.20",
      ),
    )
    assertThat(withDescription.getStringExtra(CalendarContract.Events.DESCRIPTION))
      .isEqualTo("Amount due \$84.20")

    val withNull = checkNotNull(
      buildAddToCalendarIntent(
        title = "Pay electric bill",
        dueDateIso = dueDateIso,
        description = null,
      ),
    )
    assertThat(withNull.hasExtra(CalendarContract.Events.DESCRIPTION)).isFalse()

    val withBlank = checkNotNull(
      buildAddToCalendarIntent(
        title = "Pay electric bill",
        dueDateIso = dueDateIso,
        description = "   ",
      ),
    )
    assertThat(withBlank.hasExtra(CalendarContract.Events.DESCRIPTION)).isFalse()
  }

  @Test
  fun publishNewInsights_batchedAndDigestOmitDeleteIntentAndCancelByIdAndSummary(): Unit = runBlocking {
    val deadlines = (1..3).map { idx ->
      Insight.Deadline(
        id = InsightId("deadline:$idx"),
        status = InsightStatus.NEW,
        documentIds = listOf(DocumentId("Documents/doc$idx.pdf")),
        createdAtEpochMillis = nowEpochMillis,
        title = "Deadline $idx",
        dueDateIso = today.plusDays(idx.toLong()).toString(),
        contextSnippet = "Due",
      )
    }
    val savings = Insight.StorageSavings(
      id = InsightId("savings:global"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Download/old.mp4")),
      createdAtEpochMillis = nowEpochMillis,
      reclaimableBytes = 40_000_000L,
      duplicateGroupCount = 0,
      staleFileCount = 2,
    )
    insightRepo.insightsFlow.value = deadlines + savings

    val notifier = InsightNotifier(
      app,
      searchRepo,
      insightRepo,
      dossierRepo,
      prefsRepo,
      trackingIoDispatcher,
      testScope,
    )
    assertThat(notifier.publishNewInsights(nowEpochMillis)).isEqualTo(2)

    val batchedNotif = shadowOf(notificationManager).getNotification(
      InsightNotificationPlanner.BATCHED_DEADLINES_NOTIFICATION_ID,
    )
    assertThat(batchedNotif.deleteIntent).isNull()
    assertThat(batchedNotif.actions).isNull()

    val digestNotif = shadowOf(notificationManager).getNotification(
      InsightNotificationPlanner.WEEKLY_DIGEST_NOTIFICATION_ID,
    )
    assertThat(digestNotif.deleteIntent).isNull()
    assertThat(digestNotif.actions).isNull()
    val digestContentDeepLink = InsightDeepLinkCodec.fromIntent(shadowOf(digestNotif.contentIntent).savedIntent)
    assertThat(digestContentDeepLink).isEqualTo(
      InsightDeepLink(
        target = InsightDeepLinkTarget.CLEANUP,
        notificationId = InsightNotificationPlanner.WEEKLY_DIGEST_NOTIFICATION_ID,
      ),
    )
    assertThat(prefsRepo.getPreferences().lastStorageDigestNotifiedEpochMillis).isEqualTo(nowEpochMillis)

    // Resolving a deadline cancels the batched summary; resolving savings cancels the weekly digest.
    notifier.cancelNotifications(listOf(InsightId("deadline:1")))
    assertThat(
      shadowOf(notificationManager).getNotification(InsightNotificationPlanner.BATCHED_DEADLINES_NOTIFICATION_ID),
    ).isNull()
    assertThat(
      shadowOf(notificationManager).getNotification(InsightNotificationPlanner.WEEKLY_DIGEST_NOTIFICATION_ID),
    ).isNotNull()

    notifier.cancelNotification(InsightNotificationPlanner.WEEKLY_DIGEST_NOTIFICATION_ID)
    assertThat(shadowOf(notificationManager).allNotifications).isEmpty()
  }

  @Test
  fun publishNewInsights_skipsWithoutMarkingNotifiedWhenPermissionOrToggleDisabled(): Unit = runBlocking {
    val deadline = Insight.Deadline(
      id = InsightId("deadline:perm"),
      status = InsightStatus.NEW,
      documentIds = listOf(DocumentId("Documents/Lease.pdf")),
      createdAtEpochMillis = nowEpochMillis,
      title = "Sign lease",
      dueDateIso = today.plusDays(2).toString(),
      contextSnippet = "Sign soon",
    )
    insightRepo.insightsFlow.value = listOf(deadline)
    shadowOf(notificationManager).setNotificationsEnabled(false)

    val notifier = InsightNotifier(
      app,
      searchRepo,
      insightRepo,
      dossierRepo,
      prefsRepo,
      trackingIoDispatcher,
      testScope,
    )
    assertThat(notifier.publishNewInsights(nowEpochMillis)).isEqualTo(0)
    assertThat(insightRepo.notifiedTimestamps).isEmpty()
    assertThat(shadowOf(notificationManager).allNotifications).isEmpty()
  }

  @Test
  fun publishIndexingComplete_createsChannelAndBranchesOnIndexedAndCollectionCounts(): Unit = runBlocking {
    val notifier = InsightNotifier(
      app,
      searchRepo,
      insightRepo,
      dossierRepo,
      prefsRepo,
      trackingIoDispatcher,
      testScope,
    )

    searchRepo.discoveryFlow.value = SearchDiscoverySnapshot()
    assertThat(notifier.publishIndexingComplete()).isTrue()
    val channels = shadowOf(notificationManager).notificationChannels.associateBy { it.id }
    assertThat(channels[InsightNotificationPlanner.CHANNEL_INDEX_COMPLETE]?.importance)
      .isEqualTo(NotificationManager.IMPORTANCE_DEFAULT)
    val zeroFilesNotif = shadowOf(notificationManager).getNotification(
      InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
    )
    val deepLink = InsightDeepLinkCodec.fromIntent(shadowOf(zeroFilesNotif.contentIntent).savedIntent)
    assertThat(deepLink).isEqualTo(
      InsightDeepLink(
        target = InsightDeepLinkTarget.NOW,
        notificationId = InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
      ),
    )
    assertThat(zeroFilesNotif.extras.getString(android.app.Notification.EXTRA_TEXT))
      .contains("indexed")

    searchRepo.discoveryFlow.value = SearchDiscoverySnapshot(
      searchableDocumentCount = 8,
      searchableImageCount = 4,
    )
    assertThat(notifier.publishIndexingComplete()).isTrue()
    val filesNoCollectionsNotif = shadowOf(notificationManager).getNotification(
      InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
    )
    assertThat(filesNoCollectionsNotif.extras.getString(android.app.Notification.EXTRA_TEXT))
      .isEqualTo("12 files indexed on-device. Open Now to search inside your PDFs and images.")

    dossierRepo.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "Taxes", documentIds = listOf(DocumentId("Documents/w2.pdf"))),
    )
    assertThat(notifier.publishIndexingComplete()).isTrue()
    val singleDossierNotif = shadowOf(notificationManager).getNotification(
      InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
    )
    assertThat(singleDossierNotif.extras.getString(android.app.Notification.EXTRA_TEXT))
      .contains("1 collection")

    dossierRepo.dossiersFlow.value = listOf(
      Dossier(id = "dos-1", name = "Taxes", documentIds = listOf(DocumentId("Documents/w2.pdf"))),
      Dossier(id = "dos-2", name = "Apartment", documentIds = listOf(DocumentId("Documents/lease.pdf"))),
    )
    assertThat(notifier.publishIndexingComplete()).isTrue()
    val multiDossierNotif = shadowOf(notificationManager).getNotification(
      InsightNotificationPlanner.INDEX_COMPLETE_NOTIFICATION_ID,
    )
    assertThat(multiDossierNotif.extras.getString(android.app.Notification.EXTRA_TEXT))
      .contains("2 collections")
    assertThat(searchRepo.observedMaxSuggestions).containsExactly(0, 0, 0, 0)
  }

  @Test
  fun publishIndexingComplete_skipsWhenNotificationsDisabled(): Unit = runBlocking {
    shadowOf(notificationManager).setNotificationsEnabled(false)
    val notifier = InsightNotifier(
      app,
      searchRepo,
      insightRepo,
      dossierRepo,
      prefsRepo,
      trackingIoDispatcher,
      testScope,
    )

    assertThat(notifier.publishIndexingComplete()).isFalse()
    assertThat(shadowOf(notificationManager).allNotifications).isEmpty()
  }

  @Test
  fun dismissHandlerAndReceiver_syncSwipeDismissedIdsAndMarkDone() {
    val idA = InsightId("deadline:a")
    val idB = InsightId("dup:b")
    val idC = InsightId("deadline:cal")
    val handler = InsightDismissHandler(insightRepo, testScope)
    var completed = false

    handler.handleSwipeDismiss(listOf(idA, idB)) { completed = true }
    assertThat(completed).isTrue()
    assertThat(insightRepo.statusUpdatesMap).containsEntry(idA, InsightStatus.DISMISSED)
    assertThat(insightRepo.statusUpdatesMap).containsEntry(idB, InsightStatus.DISMISSED)

    handler.markDone(idC)
    assertThat(insightRepo.statusUpdatesMap).containsEntry(idC, InsightStatus.DONE)

    val dismissId = InsightId("deadline:rx")
    val receiverDismissIntent = InsightDeepLinkCodec.createDismissBroadcastIntent(app, listOf(dismissId))
    val receiver = InsightDismissReceiver { handler }
    receiver.onReceive(app, Intent("other.action"))
    assertThat(Shadow.extract<ShadowBroadcastReceiver>(receiver).wentAsync()).isFalse()
    assertThat(insightRepo.statusUpdatesMap).doesNotContainKey(dismissId)

    val pendingResult = createPendingResult()
    val shadowPendingResult = Shadow.extract<ShadowBroadcastPendingResult>(pendingResult)
    attachPendingResult(receiver, pendingResult)
    receiver.onReceive(app, receiverDismissIntent)
    assertThat(Shadow.extract<ShadowBroadcastReceiver>(receiver).wentAsync()).isTrue()
    assertThat(shadowPendingResult.future.isDone).isTrue()
    assertThat(insightRepo.statusUpdatesMap).containsEntry(dismissId, InsightStatus.DISMISSED)

    val nullHandlerReceiver = InsightDismissReceiver { null }
    val nullPendingResult = createPendingResult()
    val nullShadowPendingResult = Shadow.extract<ShadowBroadcastPendingResult>(nullPendingResult)
    attachPendingResult(nullHandlerReceiver, nullPendingResult)
    nullHandlerReceiver.onReceive(app, receiverDismissIntent)
    assertThat(Shadow.extract<ShadowBroadcastReceiver>(nullHandlerReceiver).wentAsync()).isTrue()
    assertThat(nullShadowPendingResult.future.isDone).isTrue()
  }

  private fun createPendingResult(): BroadcastReceiver.PendingResult = ReflectionHelpers.callStaticMethod(
    ShadowBroadcastPendingResult::class.java,
    "create",
    ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 0),
    ReflectionHelpers.ClassParameter.from(String::class.java, null),
    ReflectionHelpers.ClassParameter.from(Bundle::class.java, null),
    ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false),
  )

  private fun attachPendingResult(
    receiver: BroadcastReceiver,
    pendingResult: BroadcastReceiver.PendingResult,
  ) {
    ReflectionHelpers.callInstanceMethod<Unit>(
      receiver,
      "setPendingResult",
      ReflectionHelpers.ClassParameter.from(BroadcastReceiver.PendingResult::class.java, pendingResult),
    )
  }

  private class FakeInsightRepository : BaseFakeInsightRepository() {
    val insightsFlow: MutableStateFlow<List<Insight>>
      get() = insights
    val statusUpdatesMap = mutableMapOf<InsightId, InsightStatus>()
    val notifiedTimestamps = mutableMapOf<InsightId, Long>()

    override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> = insightsFlow

    override suspend fun updateStatus(id: InsightId, status: InsightStatus) {
      statusUpdatesMap[id] = status
      super.updateStatus(id, status)
    }

    override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) {
      notifiedTimestamps[id] = notifiedAtEpochMillis
      super.markNotified(id, notifiedAtEpochMillis)
    }
  }

  private class FakeDossierRepository : BaseFakeDossierRepository() {
    val dossiersFlow: MutableStateFlow<List<Dossier>>
      get() = dossiers
  }

  private class FakeUserPreferencesRepository : BaseFakeUserPreferencesRepository()

  private class FakeSearchRepository : BaseFakeSearchRepository() {
    val discoveryFlow: MutableStateFlow<SearchDiscoverySnapshot>
      get() = discovery
    val observedMaxSuggestions = mutableListOf<Int>()

    override fun observeSearchDiscovery(maxSuggestions: Int): Flow<SearchDiscoverySnapshot> {
      observedMaxSuggestions.add(maxSuggestions)
      return discoveryFlow
    }
  }
}
