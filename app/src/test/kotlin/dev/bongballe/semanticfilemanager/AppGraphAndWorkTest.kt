package dev.bongballe.semanticfilemanager

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.google.common.util.concurrent.Futures
import dev.bongballe.data.embedding.EmbedderTransientException
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierLabelContext
import dev.bongballe.data.llm.LlmBackgroundBlockedException
import dev.bongballe.data.llm.LlmQuotaExceededException
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.data.testing.fakes.FakeAppLifecycleMonitor
import dev.bongballe.data.testing.fakes.FakeUserPreferencesRepository
import dev.bongballe.libs.base.AppLifecycleState
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.UserPreferences
import dev.bongballe.semanticfilemanager.notifications.InsightDismissReceiver
import dev.bongballe.semanticfilemanager.notifications.InsightNotificationPublisher
import dev.bongballe.semanticfilemanager.notifications.NoOpInsightNotificationPublisher
import dev.bongballe.semanticfilemanager.work.IndexWorkScheduler
import dev.bongballe.semanticfilemanager.work.IndexWorker
import dev.bongballe.semanticfilemanager.work.QuotaRetryRequest
import dev.bongballe.semanticfilemanager.work.SemanticFileManagerWorkerFactory
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import dev.bongballe.data.testing.fakes.FakeDocumentAskRepository as BaseFakeDocumentAskRepository
import dev.bongballe.data.testing.fakes.FakeDocumentIndexer as BaseFakeDocumentIndexer
import dev.bongballe.data.testing.fakes.FakeDossierRepository as BaseFakeDossierRepository
import dev.bongballe.data.testing.fakes.FakeFileStorageRepository as BaseFakeFileStorageRepository

@RunWith(RobolectricTestRunner::class)
@Config(application = SemanticFileManagerApp::class)
class AppGraphAndWorkTest {

  private lateinit var app: SemanticFileManagerApp

  @Before
  fun setUp() {
    app = RuntimeEnvironment.getApplication() as SemanticFileManagerApp
    WorkManagerTestInitHelper.initializeTestWorkManager(app)
  }

  @Test
  fun mergedManifest_configuresPermissionsBackupDisabledAndRtlSupport() {
    @Suppress("DEPRECATION")
    val pkgInfo = app.packageManager.getPackageInfo(
      app.packageName,
      PackageManager.GET_PERMISSIONS or
        PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or
        PackageManager.GET_ACTIVITIES,
    )
    val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
    val componentNames = buildSet {
      pkgInfo.services?.forEach { add(it.name) }
      pkgInfo.receivers?.forEach { add(it.name) }
    }
    val flags = app.applicationInfo.flags
    val mainActivity = pkgInfo.activities?.first { it.name == MainActivity::class.java.name }
    val dismissReceiver = pkgInfo.receivers?.first { it.name == InsightDismissReceiver::class.java.name }

    assertThat(permissions).contains(Manifest.permission.INTERNET)
    assertThat(permissions).contains(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
    assertThat(permissions).contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
    assertThat(flags and ApplicationInfo.FLAG_ALLOW_BACKUP).isEqualTo(0)
    assertThat(flags and ApplicationInfo.FLAG_SUPPORTS_RTL).isNotEqualTo(0)
    assertThat(mainActivity?.launchMode).isEqualTo(ActivityInfo.LAUNCH_SINGLE_TOP)
    assertThat(dismissReceiver?.exported).isFalse()
    assertThat(componentNames).doesNotContain(
      "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
    )
    assertThat(componentNames).doesNotContain(
      "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
    )
    assertThat(componentNames).doesNotContain(
      "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
    )
  }

  @Test
  fun appLifecycleMonitor_tracksForegroundAndBackgroundTransitionsThroughAppGraph() {
    val monitor = app.appGraph.appLifecycleMonitor
    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.BACKGROUND)

    val controller = Robolectric.buildActivity(TestActivity::class.java)
      .create()
      .start()
      .resume()
    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.FOREGROUND)

    controller.pause().stop().destroy()
    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.BACKGROUND)
  }

  class TestActivity : Activity()

  @Test
  fun workScheduler_enqueuesWorkUsesKeepAndUpdatePoliciesAndMarksPendingResync() {
    val indexer = FakeDocumentIndexer()
    val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val scheduler = IndexWorkScheduler(app, indexer, testScope, Dispatchers.Unconfined)
      scheduler.requestImmediateSync()
      scheduler.requestImmediateSync()
      scheduler.enqueueFullSync()
      scheduler.schedulePeriodicSync()
      scheduler.schedulePeriodicSync()
      scheduler.ensureMediaStoreObserverScheduled()
      scheduler.ensureMediaStoreObserverScheduled()

      val workManager = WorkManager.getInstance(app)
      assertThat(indexer.pendingResyncCalls).isEqualTo(2)
      assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_IMMEDIATE_SYNC).get()).hasSize(1)
      assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_MANUAL_FULL_SYNC).get()).hasSize(1)
      assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_PERIODIC_SYNC).get()).hasSize(1)
      assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_MEDIA_OBSERVER).get()).hasSize(1)
    } finally {
      testScope.cancel()
    }
  }

  @Test
  fun workScheduler_dispatchesEnqueueOntoInjectedIoContext(): Unit = runBlocking {
    val mainThreadName = Thread.currentThread().name
    val workerThreadName = AtomicReference<String?>(null)
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread {
        workerThreadName.set(Thread.currentThread().name)
        runnable.run()
      }.apply { name = "sfm-scheduler-io-test" }
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val indexer = FakeDocumentIndexer()
      val scheduler = IndexWorkScheduler(app, indexer, testScope, workerDispatcher)
      scheduler.ensureMediaStoreObserverScheduledNow()

      assertThat(workerThreadName.get()).isEqualTo("sfm-scheduler-io-test")
      assertThat(workerThreadName.get()).isNotEqualTo(mainThreadName)
      assertThat(
        WorkManager.getInstance(app).getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_MEDIA_OBSERVER).get(),
      ).hasSize(1)
    } finally {
      testScope.cancel()
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun indexWorker_failsWithoutSyncingWhenStoragePermissionIsRevoked(): Unit = runBlocking {
    val indexer = FakeDocumentIndexer()
    val storage = FakeFileStorageRepository()
    var observerRescheduled = false

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      hasPermission = false,
      rescheduleObserver = true,
      onReschedule = { observerRescheduled = true },
    )

    val result = worker.doWork()
    assertThat(result).isEqualTo(ListenableWorker.Result.failure())
    assertThat(indexer.syncCount).isEqualTo(0)
    assertThat(storage.purgeCount).isEqualTo(0)
    assertThat(observerRescheduled).isFalse()
  }

  @Test
  fun indexWorker_syncsPurgesTrashAndReschedulesObserver(): Unit = runBlocking {
    val indexer = FakeDocumentIndexer()
    val storage = FakeFileStorageRepository()
    var observerRescheduled = false
    var observerEnsured = false
    var publishCalls = 0
    val publisher = object : InsightNotificationPublisher {
      override suspend fun publishNewInsights(nowEpochMillis: Long): Int {
        publishCalls += 1
        return 1
      }
      override fun cancelNotification(notificationId: Int) = Unit
      override fun cancelNotifications(insightIds: Collection<InsightId>) = Unit
    }

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      hasPermission = true,
      rescheduleObserver = true,
      ensureObserver = true,
      onReschedule = { observerRescheduled = true },
      onEnsure = { observerEnsured = true },
      notificationPublisher = publisher,
    )

    val result = worker.doWork()
    assertThat(result).isEqualTo(ListenableWorker.Result.success())
    assertThat(indexer.syncCount).isEqualTo(1)
    assertThat(indexer.lastSyncMode).isEqualTo(IndexSyncMode.IMMEDIATE)
    assertThat(storage.purgeCount).isEqualTo(1)
    assertThat(publishCalls).isEqualTo(1)
    assertThat(observerRescheduled).isTrue()
    assertThat(observerEnsured).isFalse()
  }

  @Test
  fun indexWorker_periodicSyncCallsEnsureObserverAndNoOpSkipsForeground(): Unit = runBlocking {
    val indexer = FakeDocumentIndexer()
    val storage = FakeFileStorageRepository()
    var observerRescheduled = false
    var observerEnsured = false
    var foregroundCalls = 0
    val updater = ForegroundUpdater { _: Context, _: UUID, _: ForegroundInfo ->
      foregroundCalls += 1
      Futures.immediateFuture(null)
    }

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      hasPermission = true,
      rescheduleObserver = false,
      ensureObserver = true,
      syncMode = IndexSyncMode.FULL,
      onReschedule = { observerRescheduled = true },
      onEnsure = { observerEnsured = true },
      foregroundUpdater = updater,
    )

    val result = worker.doWork()
    assertThat(result).isEqualTo(ListenableWorker.Result.success())
    assertThat(indexer.syncCount).isEqualTo(1)
    assertThat(indexer.lastSyncMode).isEqualTo(IndexSyncMode.FULL)
    assertThat(observerRescheduled).isFalse()
    assertThat(observerEnsured).isTrue()
    assertThat(foregroundCalls).isEqualTo(0)
  }

  @Test
  fun indexWorker_promotesForegroundAndThrottlesProgressUpdatesViaCallback(): Unit = runBlocking {
    val clock = AtomicLong(1_000L)
    val indexer = FakeDocumentIndexer(
      progressEvents = listOf(
        1_000L to IndexProgress.Indexing(1, 3, "a.pdf", isFullMediaPass = true),
        1_400L to IndexProgress.Indexing(2, 3, "b.pdf", isFullMediaPass = true),
        2_200L to IndexProgress.Indexing(3, 3, "c.pdf", isFullMediaPass = true),
      ),
      clock = clock,
    )
    val storage = FakeFileStorageRepository()
    val postedTitles = mutableListOf<String>()
    val updater = ForegroundUpdater { _: Context, _: UUID, info: ForegroundInfo ->
      postedTitles.add(info.notification.extras.getString(android.app.Notification.EXTRA_TITLE).orEmpty())
      Futures.immediateFuture(null)
    }

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      hasPermission = true,
      rescheduleObserver = false,
      syncMode = IndexSyncMode.FULL,
      onReschedule = {},
      foregroundUpdater = updater,
      clockMillis = { clock.get() },
    )

    val result = worker.doWork()
    assertThat(result).isEqualTo(ListenableWorker.Result.success())
    assertThat(postedTitles).hasSize(2)
    assertThat(postedTitles.all { it.isNotBlank() }).isTrue()
  }

  @Test
  fun indexWorker_retriesOnEmbeddingQuotaAndTransientErrorsWithoutPurging(): Unit = runBlocking {
    for (error in listOf(
      EmbeddingQuotaExceededException("Quota hit", retryDelayMillis = 60_000L),
      EmbedderTransientException("AICore busy"),
    )) {
      val indexer = FakeDocumentIndexer(throwOnSync = error)
      val storage = FakeFileStorageRepository()
      var observerRescheduled = false

      val worker = buildWorker(
        indexer = indexer,
        storage = storage,
        hasPermission = true,
        rescheduleObserver = true,
        onReschedule = { observerRescheduled = true },
      )

      val result = worker.doWork()
      assertThat(result).isEqualTo(ListenableWorker.Result.retry())
      assertThat(indexer.syncCount).isEqualTo(1)
      assertThat(storage.purgeCount).isEqualTo(0)
      assertThat(observerRescheduled).isFalse()
    }
  }

  @Test
  fun indexWorker_readsLivePreferencesWithoutRunningLlmEnrichment(): Unit = runBlocking {
    val prefsRepo = FakeUserPreferencesRepository(
      UserPreferences(
        excludedRelativeDirs = setOf("Documents/Private"),
        ocrEnabled = false,
        smartDossierLabelsEnabled = true,
      ),
    )
    val indexer = FakeDocumentIndexer()
    val storage = FakeFileStorageRepository()

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      userPreferences = prefsRepo,
      hasPermission = true,
      rescheduleObserver = false,
      syncMode = IndexSyncMode.FULL,
      onReschedule = {},
    )
    assertThat(worker.doWork()).isEqualTo(ListenableWorker.Result.success())
    assertThat(indexer.lastExcludedDirs).containsExactly("Documents/Private")
    assertThat(indexer.lastOcrEnabled).isFalse()
  }

  @Test
  fun dossierLabelEnricher_gatesOnForegroundToggleAndAvailability(): Unit = runBlocking {
    val autoDoc = DocumentId("Documents/tax-2026.pdf")
    val userDoc = DocumentId("Documents/notes.txt")
    val labeledDoc = DocumentId("Documents/lease.pdf")
    val dossierRepo = FakeDossierRepository(
      listOf(
        Dossier(id = "dos-auto", name = "Auto", documentIds = listOf(autoDoc)),
        Dossier(id = "dos-user", name = "Mine", documentIds = listOf(userDoc), isUserRenamed = true),
        Dossier(id = "dos-llm", name = "Housing", documentIds = listOf(labeledDoc), isLlmLabeled = true),
      ),
    )
    val prefsRepo = FakeUserPreferencesRepository(UserPreferences(smartDossierLabelsEnabled = true))
    val lifecycle = FakeAppLifecycleMonitor(AppLifecycleState.BACKGROUND)
    val askRepo = FakeDocumentAskRepository(
      availability = LlmAvailability.Ready("Gemini Nano"),
      suggestedLabel = "Tax Filing",
    )
    val enricher = DossierLabelEnricher(dossierRepo, askRepo, prefsRepo, lifecycle)

    // Backgrounded app skips without touching LLM.
    assertThat(enricher.enrichAutoDossiers()).isEqualTo(0)
    assertThat(askRepo.labelCalls).isEqualTo(0)

    // Foreground app enriches only unlabeled auto dossier.
    lifecycle.mutableState.value = AppLifecycleState.FOREGROUND
    assertThat(enricher.enrichAutoDossiers()).isEqualTo(1)
    assertThat(askRepo.labelCalls).isEqualTo(1)
    assertThat(dossierRepo.dossiersFlow.value.first { it.id == "dos-auto" }.name).isEqualTo("Tax Filing")
    assertThat(dossierRepo.dossiersFlow.value.first { it.id == "dos-auto" }.isLlmLabeled).isTrue()
    assertThat(dossierRepo.dossiersFlow.value.first { it.id == "dos-user" }.name).isEqualTo("Mine")
    assertThat(dossierRepo.dossiersFlow.value.first { it.id == "dos-llm" }.name).isEqualTo("Housing")

    // Disabled toggle skips enrichment.
    prefsRepo.setSmartDossierLabelsEnabled(false)
    dossierRepo.dossiersFlow.value = listOf(Dossier(id = "dos-auto-2", name = "Auto2", documentIds = listOf(autoDoc)))
    askRepo.labelCalls = 0
    assertThat(enricher.enrichAutoDossiers()).isEqualTo(0)
    assertThat(askRepo.labelCalls).isEqualTo(0)

    // Downloadable/Unavailable LLM skips enrichment cleanly.
    prefsRepo.setSmartDossierLabelsEnabled(true)
    val downloadableEnricher = DossierLabelEnricher(
      dossierRepository = dossierRepo,
      documentAskRepository = FakeDocumentAskRepository(
        availability = LlmAvailability.Downloadable,
        suggestedLabel = "Ignored",
      ),
      userPreferences = prefsRepo,
      appLifecycleMonitor = lifecycle,
    )
    assertThat(downloadableEnricher.enrichAutoDossiers()).isEqualTo(0)
  }

  @Test
  fun dossierLabelEnricher_marksNullSuggestionsAttemptedSoLaterDossiersRun(): Unit = runBlocking {
    val dossiers = (1..7).map { idx ->
      Dossier(
        id = "dos-$idx",
        name = "Auto $idx",
        documentIds = listOf(DocumentId("Documents/doc-$idx.txt")),
      )
    }
    val dossierRepo = FakeDossierRepository(dossiers)
    val labels = (1..5).associate { "doc-$it.txt" to null } +
      mapOf("doc-6.txt" to "Six", "doc-7.txt" to "Seven")
    val askRepo = FakeDocumentAskRepository(
      availability = LlmAvailability.Ready("Gemini Nano"),
      suggestedLabel = null,
      labelByTitle = labels,
    )
    val enricher = DossierLabelEnricher(
      dossierRepository = dossierRepo,
      documentAskRepository = askRepo,
      userPreferences = FakeUserPreferencesRepository(UserPreferences(smartDossierLabelsEnabled = true)),
      appLifecycleMonitor = FakeAppLifecycleMonitor(AppLifecycleState.FOREGROUND),
    )

    assertThat(enricher.enrichAutoDossiers(maxDossiersPerRun = 5)).isEqualTo(0)
    assertThat(dossierRepo.dossiersFlow.value.take(5).all { it.enrichmentAttempted }).isTrue()

    assertThat(enricher.enrichAutoDossiers(maxDossiersPerRun = 5)).isEqualTo(2)
    assertThat(dossierRepo.dossiersFlow.value.first { it.id == "dos-6" }.name).isEqualTo("Six")
    assertThat(dossierRepo.dossiersFlow.value.first { it.id == "dos-7" }.name).isEqualTo("Seven")
  }

  @Test
  fun dossierLabelEnricher_stopsWithoutMarkingAttemptedOnBackgroundBlockAndQuotaCooldown(): Unit = runBlocking {
    val clock = AtomicLong(10_000L)
    val dossiers = listOf(
      Dossier(id = "dos-1", name = "Auto 1", documentIds = listOf(DocumentId("Documents/a.txt"))),
      Dossier(id = "dos-2", name = "Auto 2", documentIds = listOf(DocumentId("Documents/b.txt"))),
    )
    val dossierRepo = FakeDossierRepository(dossiers)
    val lifecycle = FakeAppLifecycleMonitor(AppLifecycleState.FOREGROUND)
    val prefs = FakeUserPreferencesRepository(UserPreferences(smartDossierLabelsEnabled = true))

    var nextError: RuntimeException? = LlmBackgroundBlockedException("Blocked")
    val askRepo = FakeDocumentAskRepository(
      availability = LlmAvailability.Ready("Gemini Nano"),
      suggestedLabel = "Taxes",
      onSuggest = {
        nextError?.let { throw it }
      },
    )
    val enricher = DossierLabelEnricher(
      dossierRepository = dossierRepo,
      documentAskRepository = askRepo,
      userPreferences = prefs,
      appLifecycleMonitor = lifecycle,
      clockMillis = { clock.get() },
    )

    assertThat(enricher.enrichAutoDossiers()).isEqualTo(0)
    assertThat(askRepo.labelCalls).isEqualTo(1)
    assertThat(dossierRepo.dossiersFlow.value.none { it.enrichmentAttempted }).isTrue()

    nextError = LlmQuotaExceededException("Quota", retryDelayMillis = 60_000L)
    assertThat(enricher.enrichAutoDossiers()).isEqualTo(0)
    assertThat(askRepo.labelCalls).isEqualTo(2)
    assertThat(dossierRepo.dossiersFlow.value.none { it.enrichmentAttempted }).isTrue()

    // Within cooldown window, enricher skips without calling LLM again.
    nextError = null
    clock.set(50_000L)
    assertThat(enricher.enrichAutoDossiers()).isEqualTo(0)
    assertThat(askRepo.labelCalls).isEqualTo(2)

    // Once cooldown expires, enrichment resumes and labels both dossiers.
    clock.set(70_001L)
    assertThat(enricher.enrichAutoDossiers()).isEqualTo(2)
    assertThat(askRepo.labelCalls).isEqualTo(4)
    assertThat(dossierRepo.dossiersFlow.value.all { it.isLlmLabeled && it.name == "Taxes" }).isTrue()
  }

  @Test
  fun indexWorker_publishesIndexingCompleteOnlyWhenEligibleAndNoInsightNotifications(): Unit = runBlocking {
    suspend fun runCase(
      completed: IndexProgress.Completed,
      notifyOnComplete: Boolean,
      insightNotificationsPosted: Int,
      isAppInForeground: Boolean = false,
    ): Int {
      var completeCalls = 0
      val publisher = object : InsightNotificationPublisher {
        override suspend fun publishNewInsights(nowEpochMillis: Long): Int = insightNotificationsPosted
        override suspend fun publishIndexingComplete(): Boolean {
          completeCalls += 1
          return true
        }
        override fun cancelNotification(notificationId: Int) = Unit
        override fun cancelNotifications(insightIds: Collection<InsightId>) = Unit
      }
      val worker = buildWorker(
        indexer = FakeDocumentIndexer(completed = completed),
        storage = FakeFileStorageRepository(),
        hasPermission = true,
        rescheduleObserver = false,
        notifyOnComplete = notifyOnComplete,
        onReschedule = {},
        notificationPublisher = publisher,
        isAppInForeground = { isAppInForeground },
      )
      assertThat(worker.doWork()).isEqualTo(ListenableWorker.Result.success())
      return completeCalls
    }

    // Initial sync with files and 0 insight notifications notifies completion.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 3,
          skippedCount = 0,
          removedCount = 0,
          isInitialIndex = true,
        ),
        notifyOnComplete = false,
        insightNotificationsPosted = 0,
      ),
    ).isEqualTo(1)

    // Initial sync in the foreground skips completion notification.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 3,
          skippedCount = 0,
          removedCount = 0,
          isInitialIndex = true,
        ),
        notifyOnComplete = false,
        insightNotificationsPosted = 0,
        isAppInForeground = true,
      ),
    ).isEqualTo(0)

    // Initial sync when insight notifications were already posted skips completion notification.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 3,
          skippedCount = 0,
          removedCount = 0,
          isInitialIndex = true,
        ),
        notifyOnComplete = false,
        insightNotificationsPosted = 1,
      ),
    ).isEqualTo(0)

    // Routine incremental sync without notifyOnComplete skips completion notification.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 2,
          skippedCount = 5,
          removedCount = 0,
          isInitialIndex = false,
        ),
        notifyOnComplete = false,
        insightNotificationsPosted = 0,
      ),
    ).isEqualTo(0)

    // Manual full sync with indexed files and 0 insight notifications notifies completion.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 4,
          skippedCount = 5,
          removedCount = 0,
          isInitialIndex = false,
        ),
        notifyOnComplete = true,
        insightNotificationsPosted = 0,
      ),
    ).isEqualTo(1)

    // Manual full sync in the foreground skips completion notification.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 4,
          skippedCount = 5,
          removedCount = 0,
          isInitialIndex = false,
        ),
        notifyOnComplete = true,
        insightNotificationsPosted = 0,
        isAppInForeground = true,
      ),
    ).isEqualTo(0)

    // Manual full sync with 0 newly indexed files skips completion notification.
    assertThat(
      runCase(
        completed = IndexProgress.Completed(
          indexedCount = 0,
          skippedCount = 5,
          removedCount = 0,
          isInitialIndex = false,
        ),
        notifyOnComplete = true,
        insightNotificationsPosted = 0,
      ),
    ).isEqualTo(0)
  }

  @Test
  fun workScheduler_enqueueFullSyncSetsNotifyOnCompleteTrue(): Unit = runBlocking {
    val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val scheduler = IndexWorkScheduler(app, FakeDocumentIndexer(), testScope, Dispatchers.Unconfined)
      val inputData = scheduler.buildFullSyncInputData()
      assertThat(inputData.getBoolean(IndexWorker.INPUT_NOTIFY_ON_COMPLETE, false)).isTrue()
      assertThat(inputData.getString(IndexWorker.INPUT_SYNC_MODE)).isEqualTo(IndexSyncMode.FULL.name)

      scheduler.enqueueFullSync()
      val workManager = WorkManager.getInstance(app)
      assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_MANUAL_FULL_SYNC).get()).hasSize(1)
    } finally {
      testScope.cancel()
    }
  }

  @Test
  fun indexWorker_schedulesQuotaRetryOnPositiveDelayAndFallsBackToRetryOnNonPositiveDelay(): Unit = runBlocking {
    var scheduledRequest: QuotaRetryRequest? = null
    val positiveWorker = buildWorker(
      indexer = FakeDocumentIndexer(
        throwOnSync = EmbeddingQuotaExceededException("Quota hit", retryDelayMillis = 45_000L),
      ),
      storage = FakeFileStorageRepository(),
      hasPermission = true,
      rescheduleObserver = true,
      ensureObserver = false,
      notifyOnComplete = true,
      requireChargingIdle = true,
      syncMode = IndexSyncMode.FULL,
      onReschedule = {},
      onScheduleQuotaRetry = { request -> scheduledRequest = request },
    )

    assertThat(positiveWorker.doWork()).isEqualTo(ListenableWorker.Result.success())
    assertThat(scheduledRequest).isEqualTo(
      QuotaRetryRequest(
        syncMode = IndexSyncMode.FULL,
        delayMillis = 45_000L,
        rescheduleObserver = true,
        ensureObserver = false,
        notifyOnComplete = true,
        requireChargingIdle = true,
        originWorkId = positiveWorker.id,
      ),
    )

    var nonPositiveScheduled = false
    val nonPositiveStorage = FakeFileStorageRepository()
    val nonPositiveWorker = buildWorker(
      indexer = FakeDocumentIndexer(
        throwOnSync = EmbeddingQuotaExceededException("Quota hit", retryDelayMillis = 0L),
      ),
      storage = nonPositiveStorage,
      hasPermission = true,
      rescheduleObserver = true,
      onReschedule = {},
      onScheduleQuotaRetry = { nonPositiveScheduled = true },
    )

    assertThat(nonPositiveWorker.doWork()).isEqualTo(ListenableWorker.Result.retry())
    assertThat(nonPositiveScheduled).isFalse()
    assertThat(nonPositiveStorage.purgeCount).isEqualTo(0)
  }

  @Test
  fun workScheduler_scheduleQuotaRetryNowIsolatesQueuesPreservesConstraintsAndUsesKeepPolicy(): Unit = runBlocking {
    val mainThreadName = Thread.currentThread().name
    val workerThreadName = AtomicReference<String?>(null)
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread {
        workerThreadName.set(Thread.currentThread().name)
        runnable.run()
      }.apply { name = "sfm-quota-retry-io-test" }
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val scheduler = IndexWorkScheduler(app, FakeDocumentIndexer(), testScope, workerDispatcher)
      val workManager = WorkManager.getInstance(app)

      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.FULL,
          delayMillis = 30_000L,
          rescheduleObserver = false,
          ensureObserver = true,
          notifyOnComplete = false,
          requireChargingIdle = true,
          originWorkId = UUID.randomUUID(),
        ),
      )
      assertThat(workerThreadName.get()).isEqualTo("sfm-quota-retry-io-test")
      assertThat(workerThreadName.get()).isNotEqualTo(mainThreadName)
      val constrainedWork = workManager
        .getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY_CONSTRAINED)
        .get()
        .single()
      assertThat(constrainedWork.constraints.requiresCharging()).isTrue()
      assertThat(constrainedWork.constraints.requiresDeviceIdle()).isTrue()

      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.FULL,
          delayMillis = 30_000L,
          rescheduleObserver = false,
          ensureObserver = false,
          notifyOnComplete = true,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      val fullWorkId = workManager
        .getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY_FULL)
        .get()
        .single()
        .id

      // Repeating FULL retry keeps existing queued work (KEEP policy instead of resetting timer).
      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.FULL,
          delayMillis = 90_000L,
          rescheduleObserver = false,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      assertThat(
        workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY_FULL).get().single().id,
      ).isEqualTo(fullWorkId)

      // Unconstrained IMMEDIATE retry forces ensureObserver = true while unconstrained FULL preserves false.
      val immediateInput = scheduler.buildQuotaRetryInputData(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.IMMEDIATE,
          delayMillis = 30_000L,
          rescheduleObserver = false,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      assertThat(immediateInput.getBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, false)).isTrue()
      assertThat(immediateInput.getBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, true)).isFalse()

      // Observer-originated quota retry folds rescheduleObserver into ensureObserver and clears rescheduleObserver.
      val observerInput = scheduler.buildQuotaRetryInputData(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.IMMEDIATE,
          delayMillis = 30_000L,
          rescheduleObserver = true,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      assertThat(observerInput.getBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, true)).isFalse()
      assertThat(observerInput.getBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, false)).isTrue()

      val fullInput = scheduler.buildQuotaRetryInputData(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.FULL,
          delayMillis = 30_000L,
          rescheduleObserver = false,
          ensureObserver = false,
          notifyOnComplete = true,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      assertThat(fullInput.getBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, true)).isFalse()

      // IMMEDIATE retry uses its own queue and does not overwrite the pending FULL retry.
      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.IMMEDIATE,
          delayMillis = 30_000L,
          rescheduleObserver = true,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      val immediateWorkId = workManager
        .getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY)
        .get()
        .single()
        .id
      assertThat(immediateWorkId).isNotEqualTo(fullWorkId)
      assertThat(
        workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY_FULL).get().single().id,
      ).isEqualTo(fullWorkId)

      // External duplicate IMMEDIATE retry with a different originWorkId keeps the existing queued work.
      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.IMMEDIATE,
          delayMillis = 120_000L,
          rescheduleObserver = true,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = UUID.randomUUID(),
        ),
      )
      assertThat(
        workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY).get().single().id,
      ).isEqualTo(immediateWorkId)

      // Self-re-enqueue from the active quota retry chains a follow-up item (APPEND_OR_REPLACE).
      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.IMMEDIATE,
          delayMillis = 120_000L,
          rescheduleObserver = true,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = immediateWorkId,
        ),
      )
      val chainedWork = workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY).get()
      assertThat(chainedWork).hasSize(2)
      assertThat(chainedWork.any { it.id != immediateWorkId && it.state == androidx.work.WorkInfo.State.BLOCKED })
        .isTrue()

      // A third call with the same originWorkId keeps the already-chained follow-up without duplicating it.
      scheduler.scheduleQuotaRetryNow(
        QuotaRetryRequest(
          syncMode = IndexSyncMode.IMMEDIATE,
          delayMillis = 180_000L,
          rescheduleObserver = true,
          ensureObserver = false,
          notifyOnComplete = false,
          requireChargingIdle = false,
          originWorkId = immediateWorkId,
        ),
      )
      assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_QUOTA_RETRY).get()).hasSize(2)
    } finally {
      testScope.cancel()
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun indexWorker_catchesSecurityExceptionDuringForegroundPromotionAndSucceeds(): Unit = runBlocking {
    val clock = AtomicLong(1_000L)
    val indexer = FakeDocumentIndexer(
      progressEvents = listOf(
        1_000L to IndexProgress.Indexing(1, 2, "a.pdf", isFullMediaPass = true),
        2_500L to IndexProgress.Indexing(2, 2, "b.pdf", isFullMediaPass = true),
      ),
      clock = clock,
    )
    var foregroundCalls = 0
    val updater = ForegroundUpdater { _: Context, _: UUID, _: ForegroundInfo ->
      foregroundCalls += 1
      Futures.immediateFailedFuture(SecurityException("FGS denied by OS"))
    }
    val worker = buildWorker(
      indexer = indexer,
      storage = FakeFileStorageRepository(),
      hasPermission = true,
      rescheduleObserver = false,
      syncMode = IndexSyncMode.FULL,
      onReschedule = {},
      foregroundUpdater = updater,
      clockMillis = { clock.get() },
    )

    assertThat(worker.doWork()).isEqualTo(ListenableWorker.Result.success())
    assertThat(foregroundCalls).isEqualTo(1)
  }

  @Test
  fun workerFactory_createsIndexWorkerAndReturnsNullForUnknownClass() {
    val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val indexer = FakeDocumentIndexer()
      val scheduler = IndexWorkScheduler(app, indexer, testScope, Dispatchers.Unconfined)
      val factory = SemanticFileManagerWorkerFactory(
        documentIndexer = indexer,
        fileStorage = FakeFileStorageRepository(),
        userPreferences = FakeUserPreferencesRepository(),
        workScheduler = scheduler,
        notificationPublisher = NoOpInsightNotificationPublisher,
        appLifecycleMonitor = FakeAppLifecycleMonitor(AppLifecycleState.FOREGROUND),
      )

      var capturedParams: WorkerParameters? = null
      val worker = TestListenableWorkerBuilder<IndexWorker>(app)
        .setWorkerFactory(
          object : WorkerFactory() {
            override fun createWorker(
              appContext: Context,
              workerClassName: String,
              workerParameters: WorkerParameters,
            ): ListenableWorker? {
              capturedParams = workerParameters
              return factory.createWorker(appContext, workerClassName, workerParameters)
            }
          },
        )
        .build()
      assertThat(worker).isInstanceOf(IndexWorker::class.java)

      val unknown = factory.createWorker(
        appContext = app,
        workerClassName = "dev.bongballe.UnknownWorker",
        workerParameters = checkNotNull(capturedParams),
      )
      assertThat(unknown).isNull()
    } finally {
      testScope.cancel()
    }
  }

  private fun buildWorker(
    indexer: DocumentIndexer,
    storage: FileStorageRepository,
    userPreferences: UserPreferencesRepository = FakeUserPreferencesRepository(),
    hasPermission: Boolean,
    rescheduleObserver: Boolean,
    ensureObserver: Boolean = false,
    notifyOnComplete: Boolean = false,
    requireChargingIdle: Boolean = false,
    syncMode: IndexSyncMode = IndexSyncMode.IMMEDIATE,
    onReschedule: suspend () -> Unit,
    onEnsure: suspend () -> Unit = {},
    notificationPublisher: InsightNotificationPublisher = NoOpInsightNotificationPublisher,
    foregroundUpdater: ForegroundUpdater? = null,
    clockMillis: () -> Long = { 1_750_000_000_000L },
    isAppInForeground: () -> Boolean = { false },
    onScheduleQuotaRetry: (suspend (QuotaRetryRequest) -> Unit)? = null,
  ): IndexWorker {
    val factory = object : WorkerFactory() {
      override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
      ): ListenableWorker =
        IndexWorker(
          appContext = appContext,
          workerParams = workerParameters,
          documentIndexer = indexer,
          fileStorage = storage,
          userPreferences = userPreferences,
          onRescheduleObserver = onReschedule,
          onEnsureObserver = onEnsure,
          notificationPublisher = notificationPublisher,
          permissionChecker = { hasPermission },
          clockMillis = clockMillis,
          isAppInForeground = isAppInForeground,
          onScheduleQuotaRetry = onScheduleQuotaRetry,
        )
    }

    val builder = TestListenableWorkerBuilder<IndexWorker>(app)
      .setInputData(
        workDataOf(
          IndexWorker.INPUT_RESCHEDULE_OBSERVER to rescheduleObserver,
          IndexWorker.INPUT_ENSURE_OBSERVER to ensureObserver,
          IndexWorker.INPUT_NOTIFY_ON_COMPLETE to notifyOnComplete,
          IndexWorker.INPUT_REQUIRE_CHARGING_IDLE to requireChargingIdle,
          IndexWorker.INPUT_SYNC_MODE to syncMode.name,
        ),
      )
      .setWorkerFactory(factory)
    if (foregroundUpdater != null) {
      builder.setForegroundUpdater(foregroundUpdater)
    }
    return builder.build()
  }

  private class FakeDossierRepository(initial: List<Dossier>) : BaseFakeDossierRepository(initial) {
    val dossiersFlow
      get() = dossiers

    override suspend fun getLabelContext(
      documentIds: List<DocumentId>,
      maxDocs: Int,
      maxCharsPerDoc: Int,
    ): DossierLabelContext = DossierLabelContext(
      documentTitles = documentIds.map { it.relativePath.substringAfterLast('/') },
      excerpts = listOf("Excerpt"),
    )
  }

  private class FakeDocumentAskRepository(
    availability: LlmAvailability,
    suggestedLabel: String?,
    private val labelByTitle: Map<String, String?> = emptyMap(),
    private val onSuggest: (() -> Unit)? = null,
  ) : BaseFakeDocumentAskRepository(availability = availability, suggestedLabel = suggestedLabel) {
    var labelCalls: Int = 0

    override suspend fun suggestDossierLabel(
      documentTitles: List<String>,
      excerpts: List<String>,
    ): String? {
      labelCalls += 1
      onSuggest?.invoke()
      val firstTitle = documentTitles.firstOrNull()
      return if (firstTitle != null && firstTitle in labelByTitle) labelByTitle[firstTitle] else suggestedLabel
    }
  }

  private class FakeDocumentIndexer(
    private val throwOnSync: Throwable? = null,
    private val progressEvents: List<Pair<Long, IndexProgress>> = emptyList(),
    private val clock: AtomicLong? = null,
    private val completed: IndexProgress.Completed = IndexProgress.Completed(
      indexedCount = 2,
      skippedCount = 0,
      removedCount = 0,
    ),
  ) : BaseFakeDocumentIndexer() {
    var syncCount: Int = 0
      private set
    var pendingResyncCalls: Int = 0
      private set
    var lastSyncMode: IndexSyncMode? = null
      private set
    var lastExcludedDirs: Set<String> = emptySet()
      private set
    var lastOcrEnabled: Boolean = true
      private set

    override fun markPendingResync(mode: IndexSyncMode) {
      pendingResyncCalls += 1
    }

    override suspend fun sync(
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      syncMode: IndexSyncMode,
      ocrEnabled: Boolean,
      preferencesProvider: (suspend () -> UserPreferences)?,
      clockMillis: (() -> Long)?,
      onProgress: (IndexProgress) -> Unit,
    ): IndexProgress.Completed {
      syncCount += 1
      lastSyncMode = syncMode
      val live = preferencesProvider?.invoke()
      lastExcludedDirs = live?.excludedRelativeDirs ?: excludedRelativeDirs
      lastOcrEnabled = live?.ocrEnabled ?: ocrEnabled
      for ((timestamp, event) in progressEvents) {
        clock?.set(timestamp)
        onProgress(event)
        kotlinx.coroutines.yield()
      }
      throwOnSync?.let { throw it }
      return completed
    }
  }

  private class FakeFileStorageRepository : BaseFakeFileStorageRepository() {
    var purgeCount: Int = 0
      private set

    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int {
      purgeCount += 1
      return 0
    }
  }
}
