package dev.bongballe.semanticfilemanager

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.libs.base.AppLifecycleState
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.ScanRoot
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.semanticfilemanager.work.IndexWorkScheduler
import dev.bongballe.semanticfilemanager.work.IndexWorker
import java.io.File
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
  fun mergedManifest_excludesInternetPermissionAndDeclaresDataSyncForegroundService() {
    @Suppress("DEPRECATION")
    val pkgInfo = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
    val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()

    assertThat(permissions).doesNotContain(Manifest.permission.INTERNET)
    assertThat(permissions).contains(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
    assertThat(permissions).contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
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
  fun workScheduler_enqueuesImmediatePeriodicAndObserverWorkWithoutThrowing() {
    val scheduler = IndexWorkScheduler(app)
    scheduler.enqueueImmediateSync()
    scheduler.schedulePeriodicSync()
    scheduler.scheduleMediaStoreObserver()

    val workManager = WorkManager.getInstance(app)
    assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_IMMEDIATE_SYNC).get()).isNotEmpty()
    assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_PERIODIC_SYNC).get()).isNotEmpty()
    assertThat(workManager.getWorkInfosForUniqueWork(IndexWorkScheduler.UNIQUE_MEDIA_OBSERVER).get()).isNotEmpty()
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

    val worker = buildWorker(
      indexer = indexer,
      storage = storage,
      hasPermission = true,
      rescheduleObserver = true,
      onReschedule = { observerRescheduled = true },
    )

    val result = worker.doWork()
    assertThat(result).isEqualTo(ListenableWorker.Result.success())
    assertThat(indexer.syncCount).isEqualTo(1)
    assertThat(storage.purgeCount).isEqualTo(1)
    assertThat(observerRescheduled).isTrue()
  }

  @Test
  fun indexWorker_retriesOnEmbeddingQuotaExceededWithoutOverwritingRetry(): Unit = runBlocking {
    val indexer = FakeDocumentIndexer(
      throwOnSync = EmbeddingQuotaExceededException("Quota hit", retryDelayMillis = 60_000L),
    )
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

  private fun buildWorker(
    indexer: DocumentIndexer,
    storage: FileStorageRepository,
    hasPermission: Boolean,
    rescheduleObserver: Boolean,
    onReschedule: () -> Unit,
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
          permissionChecker = { hasPermission },
          clockMillis = { 1_750_000_000_000L },
        )
    }

    return TestListenableWorkerBuilder<IndexWorker>(app)
      .setInputData(workDataOf(IndexWorker.INPUT_RESCHEDULE_OBSERVER to rescheduleObserver))
      .setWorkerFactory(factory)
      .build()
  }

  private class FakeDocumentIndexer(private val throwOnSync: Throwable? = null) : DocumentIndexer {
    var syncCount: Int = 0
      private set
    private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
    override val progress: StateFlow<IndexProgress> = _progress

    override suspend fun sync(
      roots: Set<ScanRoot>,
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      mediaStoreVersion: String?,
      mediaStoreGeneration: Long,
    ): IndexProgress.Completed {
      syncCount += 1
      throwOnSync?.let { throw it }
      return IndexProgress.Completed(indexedCount = 2, skippedCount = 0, removedCount = 0)
    }

    override suspend fun wipeIndex() = Unit
  }

  private class FakeFileStorageRepository : FileStorageRepository {
    var purgeCount: Int = 0
      private set

    override suspend fun scanDocuments(roots: Set<ScanRoot>): List<DocumentMetadata> = emptyList()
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
