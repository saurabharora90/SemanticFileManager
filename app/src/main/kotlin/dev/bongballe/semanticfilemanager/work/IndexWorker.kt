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
import dev.bongballe.data.embedding.EmbedderTransientException
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.semanticfilemanager.R
import dev.bongballe.semanticfilemanager.notifications.InsightNotificationPublisher
import dev.bongballe.semanticfilemanager.notifications.NoOpInsightNotificationPublisher
import java.util.UUID
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Background indexing worker that reads live user preferences, syncs primary external storage into
 * ObjectBox, purges expired trash, publishes proactive notifications for newly detected insights,
 * promotes itself lazily to a `dataSync` foreground service only when there is work to index, and
 * re-arms or ensures the MediaStore content observer on completion.
 */
data class QuotaRetryRequest(
  val syncMode: IndexSyncMode,
  val delayMillis: Long,
  val rescheduleObserver: Boolean,
  val ensureObserver: Boolean,
  val notifyOnComplete: Boolean,
  val requireChargingIdle: Boolean,
  val originWorkId: UUID,
)

class IndexWorker(
  appContext: Context,
  workerParams: WorkerParameters,
  private val documentIndexer: DocumentIndexer,
  private val fileStorage: FileStorageRepository,
  private val userPreferences: UserPreferencesRepository,
  private val onRescheduleObserver: suspend () -> Unit,
  private val onEnsureObserver: suspend () -> Unit = {},
  private val notificationPublisher: InsightNotificationPublisher = NoOpInsightNotificationPublisher,
  private val permissionChecker: () -> Boolean = { Environment.isExternalStorageManager() },
  private val clockMillis: () -> Long = { System.currentTimeMillis() },
  private val isAppInForeground: () -> Boolean = { false },
  private val onScheduleQuotaRetry: (suspend (QuotaRetryRequest) -> Unit)? = null,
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
    val shouldEnsureObserver = inputData.getBoolean(INPUT_ENSURE_OBSERVER, false)
    val notifyOnComplete = inputData.getBoolean(INPUT_NOTIFY_ON_COMPLETE, false)
    val requireChargingIdle = inputData.getBoolean(INPUT_REQUIRE_CHARGING_IDLE, false)
    val syncMode = inputData.getString(INPUT_SYNC_MODE)
      ?.let { raw -> IndexSyncMode.entries.firstOrNull { it.name == raw } }
      ?: IndexSyncMode.IMMEDIATE
    val prefs = userPreferences.getPreferences()
    logcat(LogPriority.INFO) {
      "IndexWorker started: id=$id, attempt=$runAttemptCount, mode=$syncMode, " +
        "ocrEnabled=${prefs.ocrEnabled}, excludedDirs=${prefs.excludedRelativeDirs.size}, " +
        "rescheduleObserver=$shouldRescheduleObserver"
    }

    try {
      val now = clockMillis()
      val completed: IndexProgress.Completed = coroutineScope {
        val progressChannel = Channel<IndexProgress>(Channel.CONFLATED)
        val progressJob = launch {
          observeProgressAndPromoteForeground(progressChannel, syncMode)
        }
        try {
          documentIndexer.sync(
            excludedRelativeDirs = prefs.excludedRelativeDirs,
            nowEpochMillis = now,
            syncMode = syncMode,
            ocrEnabled = prefs.ocrEnabled,
            preferencesProvider = { userPreferences.getPreferences() },
            clockMillis = clockMillis,
            onProgress = { progressChannel.trySend(it) },
          )
        } finally {
          progressChannel.close()
          progressJob.join()
        }
      }

      val purged = fileStorage.purgeExpiredTrash(nowEpochMillis = clockMillis())
      val publishedNotifications = if (!isStopped) {
        val insightNotifications = notificationPublisher.publishNewInsights(nowEpochMillis = clockMillis())
        val shouldNotifyComplete =
          (completed.isInitialIndex && (completed.indexedCount + completed.skippedCount) > 0) ||
            (notifyOnComplete && completed.indexedCount > 0)
        val appInForeground = isAppInForeground()
        val completionNotified = if (insightNotifications == 0 && shouldNotifyComplete && !appInForeground) {
          notificationPublisher.publishIndexingComplete()
        } else {
          if (insightNotifications == 0 && shouldNotifyComplete && appInForeground) {
            logcat(LogPriority.DEBUG) { "Skipping indexing complete notification: app is in foreground" }
          }
          false
        }
        insightNotifications + if (completionNotified) 1 else 0
      } else {
        0
      }
      if (!isStopped) {
        when {
          shouldRescheduleObserver -> onRescheduleObserver()
          shouldEnsureObserver -> onEnsureObserver()
        }
      }
      logcat(LogPriority.INFO) {
        "IndexWorker completed: mode=$syncMode, purged=$purged, notifications=$publishedNotifications, " +
          "rescheduledObserver=${shouldRescheduleObserver && !isStopped}, " +
          "ensuredObserver=${!shouldRescheduleObserver && shouldEnsureObserver && !isStopped}, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      return Result.success()
    } catch (ce: CancellationException) {
      logcat(LogPriority.INFO) { "IndexWorker cancelled: id=$id" }
      throw ce
    } catch (e: EmbeddingQuotaExceededException) {
      val scheduler = onScheduleQuotaRetry
      if (!isStopped && e.retryDelayMillis > 0L && scheduler != null) {
        logcat(LogPriority.WARN) {
          "IndexWorker scheduling delayed quota retry: retryDelayMs=${e.retryDelayMillis}"
        }
        scheduler(
          QuotaRetryRequest(
            syncMode = syncMode,
            delayMillis = e.retryDelayMillis,
            rescheduleObserver = shouldRescheduleObserver,
            ensureObserver = shouldEnsureObserver,
            notifyOnComplete = notifyOnComplete,
            requireChargingIdle = requireChargingIdle,
            originWorkId = id,
          ),
        )
        return Result.success()
      }
      logcat(LogPriority.WARN) {
        "IndexWorker retrying after embedding quota exceeded: retryDelayMs=${e.retryDelayMillis}"
      }
      return Result.retry()
    } catch (e: EmbedderTransientException) {
      logcat(LogPriority.WARN) {
        "IndexWorker retrying after transient embedder error: ${e.message}"
      }
      return Result.retry()
    }
  }

  private suspend fun observeProgressAndPromoteForeground(
    progressChannel: Channel<IndexProgress>,
    syncMode: IndexSyncMode,
  ) {
    var channelReady = false
    var foregroundAllowed = true
    var lastProcessed = -1
    var lastPostedAtMs = 0L

    for (progress in progressChannel) {
      if (foregroundAllowed &&
        progress is IndexProgress.Indexing &&
        progress.totalCount > 0 &&
        progress.processedCount != lastProcessed
      ) {
        val nowMs = clockMillis()
        val isFirstPromotion = !channelReady
        if (isFirstPromotion || nowMs - lastPostedAtMs >= NOTIFICATION_THROTTLE_MS) {
          if (!channelReady) {
            ensureNotificationChannel()
            channelReady = true
          }
          lastProcessed = progress.processedCount
          lastPostedAtMs = nowMs
          val fullMedia = syncMode == IndexSyncMode.FULL || progress.isFullMediaPass
          val title = if (fullMedia) "Scanning photos & documents" else "Indexing local documents"
          val noun = if (fullMedia) "files" else "documents"
          val label = "Indexed ${progress.processedCount} of ${progress.totalCount} $noun"
          foregroundAllowed = setForegroundSafely(
            createForegroundInfo(
              title = title,
              progressText = label,
              processed = progress.processedCount,
              total = progress.totalCount,
            ),
          )
        }
      }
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
  } catch (e: SecurityException) {
    logcat(LogPriority.WARN) { "Foreground service promotion denied: ${e.asLog()}" }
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
    title: String,
    progressText: String,
    processed: Int = 0,
    total: Int = 0,
  ): ForegroundInfo {
    val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
    val builder =
      NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
        .setContentTitle(title)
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

  companion object {
    const val INPUT_RESCHEDULE_OBSERVER = "reschedule_observer"
    const val INPUT_ENSURE_OBSERVER = "ensure_observer"
    const val INPUT_NOTIFY_ON_COMPLETE = "notify_on_complete"
    const val INPUT_REQUIRE_CHARGING_IDLE = "require_charging_idle"
    const val INPUT_SYNC_MODE = "sync_mode"
    const val NOTIFICATION_CHANNEL_ID = "semantic_index_sync"
    private const val NOTIFICATION_ID = 1001
    private const val NOTIFICATION_THROTTLE_MS = 1_000L
  }
}
