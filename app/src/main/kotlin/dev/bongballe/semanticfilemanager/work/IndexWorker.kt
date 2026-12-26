package dev.bongballe.semanticfilemanager.work

import android.content.Context
import android.provider.MediaStore
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Background WorkManager worker that runs incremental semantic indexing and optional trash purge.
 *
 * Keeps all indexing logic inside [DocumentIndexer] (pure suspending API in `:data:index`) while
 * handling Android lifecycle, `MediaStore` generation tokens, and retry policy here in `:app`.
 */
internal class IndexWorker(
  appContext: Context,
  params: WorkerParameters,
  private val indexer: DocumentIndexer,
  private val fileStorage: FileStorageRepository,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val shouldPurgeTrash = inputData.getBoolean(KEY_PURGE_EXPIRED_TRASH, false)
    val shouldRescheduleObserver = inputData.getBoolean(KEY_RESCHEDULE_OBSERVER, false)

    return try {
      val mediaVersion = MediaStore.getVersion(applicationContext)
      val mediaGeneration = MediaStore.getGeneration(applicationContext, MediaStore.VOLUME_EXTERNAL)

      indexer.sync(
        mediaStoreVersion = mediaVersion,
        mediaStoreGeneration = mediaGeneration,
      )
      if (shouldPurgeTrash) {
        fileStorage.purgeExpiredTrash()
      }
      if (shouldRescheduleObserver) {
        IndexWorkScheduler.scheduleMediaStoreObserver(applicationContext)
      }
      Result.success()
    } catch (e: CancellationException) {
      throw e
    } catch (_: SecurityException) {
      // Storage permission not granted yet; succeed without spin-retrying until permission is granted.
      Result.success()
    } catch (_: IOException) {
      if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
    }
  }

  internal companion object {
    const val KEY_PURGE_EXPIRED_TRASH = "purge_expired_trash"
    const val KEY_RESCHEDULE_OBSERVER = "reschedule_observer"
    private const val MAX_RETRY_ATTEMPTS = 3
  }
}
