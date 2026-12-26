package dev.bongballe.semanticfilemanager.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class SemanticFileManagerWorkerFactory(
  private val indexer: DocumentIndexer,
  private val fileStorage: FileStorageRepository,
) : WorkerFactory() {

  override fun createWorker(
    appContext: Context,
    workerClassName: String,
    workerParameters: WorkerParameters,
  ): ListenableWorker? = when (workerClassName) {
    IndexWorker::class.java.name -> IndexWorker(
      appContext = appContext,
      params = workerParameters,
      indexer = indexer,
      fileStorage = fileStorage,
    )
    else -> null
  }
}
