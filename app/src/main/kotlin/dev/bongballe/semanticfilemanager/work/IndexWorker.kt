package dev.bongballe.semanticfilemanager.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.ScanRoot
import dev.bongballe.semanticfilemanager.R
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Background indexing worker that syncs supported document roots into ObjectBox, purges expired
 * trash, promotes itself to a `dataSync` foreground service with throttled progress notifications
 * and a cancel action, and re-arms the MediaStore content observer on completion.
 */
class IndexWorker(
  appContext: Context,
  workerParams: WorkerParameters,
  private val documentIndexer: DocumentIndexer,
  private val fileStorage: FileStorageRepository,
  private val onRescheduleObserver: () -> Unit,
  private val permissionChecker: () -> Boolean = { Environment.isExternalStorageManager() },
  private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : CoroutineWorker(appContext, workerParams) {

  override suspend fun doWork(): Result {
    // Guard against revoked MANAGE_EXTERNAL_STORAGE so a permission revocation never looks like
    // an empty disk and wipes the user's index.
    if (!permissionChecker()) {
      logcat(LogPriority.WARN) { "IndexWorker aborted: MANAGE_EXTERNAL_STORAGE not granted" }
      return Result.failure()
    }

    val startMark = TimeSource.Monotonic.markNow()
    val shouldRescheduleObserver = inputData.getBoolean(INPUT_RESCHEDULE_OBSERVER, false)
    val roots = parseRoots(inputData.getStringArray(INPUT_SCAN_ROOTS))
    val excludedDirs = inputData.getStringArray(INPUT_EXCLUDED_DIRS)?.toSet().orEmpty()
    logcat(LogPriority.INFO) {
      "IndexWorker started: id=$id, attempt=$runAttemptCount, roots=$roots, " +
        "excludedDirs=${excludedDirs.size}, rescheduleObserver=$shouldRescheduleObserver"
    }

    try {
      ensureNotificationChannel()
      val foregroundActive = setForegroundSafely(createForegroundInfo(progressText = "Scanning documents..."))

      val now = clockMillis()
      coroutineScope {
        val progressJob = if (foregroundActive) {
          launch {
            var lastProcessed = -1
            while (isActive) {
              delay(NOTIFICATION_THROTTLE_MS)
              val progress = documentIndexer.progress.value
              if (progress is IndexProgress.Indexing &&
                progress.totalCount > 0 &&
                progress.processedCount != lastProcessed
              ) {
                lastProcessed = progress.processedCount
                val label = "Indexed ${progress.processedCount} of ${progress.totalCount} documents"
                val posted = setForegroundSafely(
                  createForegroundInfo(
                    progressText = label,
                    processed = progress.processedCount,
                    total = progress.totalCount,
                  ),
                )
                if (!posted) break
              }
            }
          }
        } else {
          null
        }
        try {
          documentIndexer.sync(
            roots = roots,
            excludedRelativeDirs = excludedDirs,
            nowEpochMillis = now,
          )
        } finally {
          progressJob?.cancel()
        }
      }

      val purged = fileStorage.purgeExpiredTrash(nowEpochMillis = now)
      if (shouldRescheduleObserver && !isStopped) {
        onRescheduleObserver()
      }
      logcat(LogPriority.INFO) {
        "IndexWorker completed: purged=$purged, rescheduledObserver=${shouldRescheduleObserver && !isStopped}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      return Result.success()
    } catch (ce: CancellationException) {
      logcat(LogPriority.INFO) { "IndexWorker cancelled: id=$id" }
      throw ce
    } catch (e: EmbeddingQuotaExceededException) {
      logcat(LogPriority.WARN) {
        "IndexWorker retrying after embedding quota exceeded: retryDelayMs=${e.retryDelayMillis}"
      }
      return Result.retry()
    }
  }

  private suspend fun setForegroundSafely(info: ForegroundInfo): Boolean = try {
    setForeground(info)
    true
  } catch (ce: CancellationException) {
    throw ce
  } catch (e: IllegalStateException) {
    // Allowed when foreground service start is restricted by OS background launch rules.
    logcat(LogPriority.WARN) { "Foreground service promotion unavailable: ${e.asLog()}" }
    false
  }

  private fun ensureNotificationChannel() {
    val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
    val channel =
      NotificationChannel(
        NOTIFICATION_CHANNEL_ID,
        "Document indexing",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "Shows progress while Semantic File Manager indexes local documents."
      }
    manager.createNotificationChannel(channel)
  }

  private fun createForegroundInfo(
    progressText: String,
    processed: Int = 0,
    total: Int = 0,
  ): ForegroundInfo {
    val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
    val builder =
      NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
        .setContentTitle("Indexing local documents")
        .setContentText(progressText)
        .setSmallIcon(R.drawable.ic_folder)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .addAction(0, "Stop", cancelIntent)
    if (total > 0) {
      builder.setProgress(total, processed, false)
    } else {
      builder.setProgress(0, 0, true)
    }
    val notification: Notification = builder.build()
    return ForegroundInfo(
      NOTIFICATION_ID,
      notification,
      ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )
  }

  private fun parseRoots(raw: Array<String>?): Set<ScanRoot> {
    if (raw.isNullOrEmpty()) return ScanRoot.entries.toSet()
    val parsed = raw.mapNotNull { name -> ScanRoot.entries.firstOrNull { it.name == name } }.toSet()
    return parsed.ifEmpty { ScanRoot.entries.toSet() }
  }

  companion object {
    const val INPUT_RESCHEDULE_OBSERVER = "reschedule_observer"
    const val INPUT_SCAN_ROOTS = "scan_roots"
    const val INPUT_EXCLUDED_DIRS = "excluded_dirs"
    const val NOTIFICATION_CHANNEL_ID = "semantic_index_sync"
    private const val NOTIFICATION_ID = 1001
    private const val NOTIFICATION_THROTTLE_MS = 1_000L
  }
}
