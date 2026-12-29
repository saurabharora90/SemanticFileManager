package dev.bongballe.semanticfilemanager

import android.Manifest
import android.app.Activity
import android.content.Context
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
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.libs.base.AppLifecycleState
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.semanticfilemanager.work.IndexWorkScheduler
import dev.bongballe.semanticfilemanager.work.IndexWorker
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
      PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS,
    )
    val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
    val componentNames = buildSet {
      pkgInfo.services?.forEach { add(it.name) }
      pkgInfo.receivers?.forEach { add(it.name) }
    }
    val flags = app.applicationInfo.flags

    assertThat(permissions).contains(Manifest.permission.INTERNET)
    assertThat(permissions).contains(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
    assertThat(permissions).contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
    assertThat(flags and ApplicationInfo.FLAG_ALLOW_BACKUP).isEqualTo(0)
    assertThat(flags and ApplicationInfo.FLAG_SUPPORTS_RTL).isNotEqualTo(0)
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
  fun appGraph_resolvesAppEntryPoints() {
    val graph = app.appGraph
    assertThat(graph.appLifecycleMonitor).isNotNull()
    assertThat(graph.logcatInitializer).isNotNull()
    assertThat(graph.bugReportHost).isNotNull()
    assertThat(graph.workerFactory).isNotNull()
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
    val scheduler = IndexWorkScheduler(app, indexer)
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

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      hasPermission = true,
      rescheduleObserver = true,
      ensureObserver = true,
      onReschedule = { observerRescheduled = true },
      onEnsure = { observerEnsured = true },
    )

    val result = worker.doWork()
    assertThat(result).isEqualTo(ListenableWorker.Result.success())
    assertThat(indexer.syncCount).isEqualTo(1)
    assertThat(indexer.lastSyncMode).isEqualTo(IndexSyncMode.IMMEDIATE)
    assertThat(storage.purgeCount).isEqualTo(1)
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
    assertThat(postedTitles).containsExactly("Scanning photos & documents", "Scanning photos & documents")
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

  private fun buildWorker(
    indexer: DocumentIndexer,
    storage: FileStorageRepository,
    hasPermission: Boolean,
    rescheduleObserver: Boolean,
    ensureObserver: Boolean = false,
    syncMode: IndexSyncMode = IndexSyncMode.IMMEDIATE,
    onReschedule: () -> Unit,
    onEnsure: () -> Unit = {},
    foregroundUpdater: ForegroundUpdater? = null,
    clockMillis: () -> Long = { 1_750_000_000_000L },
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
          onRescheduleObserver = onReschedule,
          onEnsureObserver = onEnsure,
          permissionChecker = { hasPermission },
          clockMillis = clockMillis,
        )
    }

    val builder = TestListenableWorkerBuilder<IndexWorker>(app)
      .setInputData(
        workDataOf(
          IndexWorker.INPUT_RESCHEDULE_OBSERVER to rescheduleObserver,
          IndexWorker.INPUT_ENSURE_OBSERVER to ensureObserver,
          IndexWorker.INPUT_SYNC_MODE to syncMode.name,
        ),
      )
      .setWorkerFactory(factory)
    if (foregroundUpdater != null) {
      builder.setForegroundUpdater(foregroundUpdater)
    }
    return builder.build()
  }

  private class FakeDocumentIndexer(
    private val throwOnSync: Throwable? = null,
    private val progressEvents: List<Pair<Long, IndexProgress>> = emptyList(),
    private val clock: AtomicLong? = null,
  ) : DocumentIndexer {
    var syncCount: Int = 0
      private set
    var pendingResyncCalls: Int = 0
      private set
    var lastSyncMode: IndexSyncMode? = null
      private set
    private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
    override val progress: StateFlow<IndexProgress> = _progress

    override fun markPendingResync() {
      pendingResyncCalls += 1
    }

    override suspend fun sync(
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      syncMode: IndexSyncMode,
      onProgress: (IndexProgress) -> Unit,
    ): IndexProgress.Completed {
      syncCount += 1
      lastSyncMode = syncMode
      for ((timestamp, event) in progressEvents) {
        clock?.set(timestamp)
        onProgress(event)
        kotlinx.coroutines.yield()
      }
      throwOnSync?.let { throw it }
      return IndexProgress.Completed(indexedCount = 2, skippedCount = 0, removedCount = 0)
    }

    override suspend fun wipeIndex() = Unit
  }

  private class FakeFileStorageRepository : FileStorageRepository {
    var purgeCount: Int = 0
      private set

    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = File(appDir, id.relativePath)
    override suspend fun computeSha256(id: DocumentId): String = "0"
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument =
      error("Not used in test")
    override suspend fun restoreDocument(id: DocumentId): Boolean = false
    override suspend fun listTrashedDocuments(): List<TrashedDocument> = emptyList()
    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int {
      purgeCount += 1
      return 0
    }
    override suspend fun listDirectory(directory: File): List<File> = emptyList()
    override suspend fun renameFile(file: File, newName: String): File? = file
    override suspend fun moveFile(file: File, targetDirectory: File): File? = file
    override suspend fun copyFile(file: File, targetDirectory: File): File? = file

    private companion object {
      val appDir = File("/tmp")
    }
  }
}
