package dev.bongballe.semanticfilemanager.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.preferences.UserPreferencesRepository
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
  private val overnightEnricher: OvernightDossierEnricher,
  private val workScheduler: IndexWorkScheduler,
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
          overnightEnricher = overnightEnricher,
          onRescheduleObserver = { workScheduler.rescheduleMediaStoreObserver() },
          onEnsureObserver = { workScheduler.ensureMediaStoreObserverScheduled() },
        )
      }
      else -> {
        logcat(LogPriority.WARN) { "Unknown worker class requested: $workerClassName" }
        null
      }
    }
}
