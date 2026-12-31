package dev.bongballe.semanticfilemanager.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.semanticfilemanager.notifications.InsightNotificationPublisher
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import logcat.LogPriority
import logcat.logcat

@SingleIn(AppScope::class)
@Inject
class SemanticFileManagerWorkerFactory(
  private val documentIndexer: DocumentIndexer,
  private val fileStorage: FileStorageRepository,
  private val userPreferences: UserPreferencesRepository,
  private val workScheduler: IndexWorkScheduler,
  private val notificationPublisher: InsightNotificationPublisher,
) : WorkerFactory() {

  override fun createWorker(
    appContext: Context,
    workerClassName: String,
    workerParameters: WorkerParameters,
  ): ListenableWorker? =
    when (workerClassName) {
      IndexWorker::class.java.name -> {
        logcat(LogPriority.DEBUG) { "Creating IndexWorker: id=${workerParameters.id}" }
        IndexWorker(
          appContext = appContext,
          workerParams = workerParameters,
          documentIndexer = documentIndexer,
          fileStorage = fileStorage,
          userPreferences = userPreferences,
          onRescheduleObserver = { workScheduler.rescheduleMediaStoreObserverNow() },
          onEnsureObserver = { workScheduler.ensureMediaStoreObserverScheduledNow() },
          notificationPublisher = notificationPublisher,
        )
      }
      else -> {
        logcat(LogPriority.WARN) { "Unknown worker class requested: $workerClassName" }
        null
      }
    }
}
