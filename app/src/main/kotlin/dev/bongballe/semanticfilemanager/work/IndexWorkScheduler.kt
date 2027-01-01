package dev.bongballe.semanticfilemanager.work

import android.content.Context
import android.provider.MediaStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.IndexSyncMode
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

@ContributesTo(AppScope::class)
@BindingContainer
interface IndexWorkBindings {
  @Binds
  fun bindIndexSyncTrigger(scheduler: IndexWorkScheduler): IndexSyncTrigger
}

@SingleIn(AppScope::class)
@Inject
class IndexWorkScheduler(
  private val context: Context,
  private val documentIndexer: DocumentIndexer,
  @WithScope(AppScope::class) private val appScope: CoroutineScope,
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext,
) : IndexSyncTrigger {

  override fun requestImmediateSync() {
    documentIndexer.markPendingResync()
    enqueueImmediateSync(policy = ExistingWorkPolicy.KEEP)
  }

  override fun requestFullSync() {
    documentIndexer.markPendingResync(IndexSyncMode.FULL)
    enqueueFullSync()
  }

  fun enqueueImmediateSync(policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
    val input =
      Data.Builder()
        .putBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, false)
        .putBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, false)
        .putString(IndexWorker.INPUT_SYNC_MODE, IndexSyncMode.IMMEDIATE.name)
        .build()

    val request =
      OneTimeWorkRequestBuilder<IndexWorker>()
        .setInputData(input)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
        .build()

    appScope.launch(ioContext) {
      logcat(LogPriority.DEBUG) { "Enqueuing immediate sync" }
      WorkManager.getInstance(context)
        .enqueueUniqueWork(UNIQUE_IMMEDIATE_SYNC, policy, request)
    }
  }

  fun enqueueFullSync() {
    val request =
      OneTimeWorkRequestBuilder<IndexWorker>()
        .setInputData(buildFullSyncInputData())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
        .build()

    appScope.launch(ioContext) {
      logcat(LogPriority.DEBUG) { "Enqueuing manual full media sync" }
      WorkManager.getInstance(context)
        .enqueueUniqueWork(UNIQUE_MANUAL_FULL_SYNC, ExistingWorkPolicy.KEEP, request)
    }
  }

  internal fun buildFullSyncInputData(): Data =
    Data.Builder()
      .putBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, false)
      .putBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, false)
      .putBoolean(IndexWorker.INPUT_NOTIFY_ON_COMPLETE, true)
      .putString(IndexWorker.INPUT_SYNC_MODE, IndexSyncMode.FULL.name)
      .build()

  @android.annotation.SuppressLint("IdleBatteryChargingConstraints")
  fun schedulePeriodicSync() {
    val constraints =
      Constraints.Builder()
        .setRequiresCharging(true)
        .setRequiresDeviceIdle(true)
        .build()

    val input =
      Data.Builder()
        .putBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, false)
        .putBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, true)
        .putBoolean(IndexWorker.INPUT_REQUIRE_CHARGING_IDLE, true)
        .putString(IndexWorker.INPUT_SYNC_MODE, IndexSyncMode.FULL.name)
        .build()

    val request =
      PeriodicWorkRequestBuilder<IndexWorker>(PERIODIC_INTERVAL_HOURS, TimeUnit.HOURS)
        .setConstraints(constraints)
        .setInputData(input)
        .build()

    appScope.launch(ioContext) {
      logcat(LogPriority.DEBUG) {
        "Scheduling periodic sync (every ${PERIODIC_INTERVAL_HOURS}h, charging+idle, UPDATE)"
      }
      WorkManager.getInstance(context)
        .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_SYNC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
  }

  /**
   * Ensures a MediaStore observer is armed without replacing or chaining onto an existing one.
   * Safe to call repeatedly from `MainActivity` resume and periodic self-heal runs.
   */
  fun ensureMediaStoreObserverScheduled() {
    appScope.launch(ioContext) {
      enqueueEnsureMediaStoreObserver()
    }
  }

  internal suspend fun ensureMediaStoreObserverScheduledNow() = withContext(ioContext) {
    enqueueEnsureMediaStoreObserver()
  }

  /**
   * Re-arms the MediaStore observer after an observer-triggered [IndexWorker] run completes.
   * Call only from inside [IndexWorker] to avoid chaining duplicate observers.
   */
  internal suspend fun rescheduleMediaStoreObserverNow() = withContext(ioContext) {
    enqueueRescheduleMediaStoreObserver()
  }

  internal fun buildQuotaRetryInputData(request: QuotaRetryRequest): Data {
    val ensureObserver =
      request.ensureObserver ||
        request.rescheduleObserver ||
        (!request.requireChargingIdle && request.syncMode == IndexSyncMode.IMMEDIATE)
    return Data.Builder()
      .putBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, false)
      .putBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, ensureObserver)
      .putBoolean(IndexWorker.INPUT_NOTIFY_ON_COMPLETE, request.notifyOnComplete)
      .putBoolean(IndexWorker.INPUT_REQUIRE_CHARGING_IDLE, request.requireChargingIdle)
      .putString(IndexWorker.INPUT_SYNC_MODE, request.syncMode.name)
      .build()
  }

  @android.annotation.SuppressLint("IdleBatteryChargingConstraints")
  internal suspend fun scheduleQuotaRetryNow(request: QuotaRetryRequest) = withContext(ioContext) {
    val uniqueName = when {
      request.requireChargingIdle -> UNIQUE_QUOTA_RETRY_CONSTRAINED
      request.syncMode == IndexSyncMode.FULL -> UNIQUE_QUOTA_RETRY_FULL
      else -> UNIQUE_QUOTA_RETRY
    }
    val workManager = WorkManager.getInstance(context)
    val unfinished = workManager.getWorkInfosForUniqueWork(uniqueName).get().filter { !it.state.isFinished }
    if (unfinished.any { it.id != request.originWorkId }) {
      logcat(LogPriority.DEBUG) {
        "Keeping existing queued quota retry sync: unique=$uniqueName, mode=${request.syncMode}"
      }
      return@withContext
    }

    val clampedDelayMillis = request.delayMillis.coerceAtLeast(MIN_QUOTA_RETRY_DELAY_MS)
    val input = buildQuotaRetryInputData(request)
    val builder =
      OneTimeWorkRequestBuilder<IndexWorker>()
        .setInitialDelay(clampedDelayMillis, TimeUnit.MILLISECONDS)
        .setInputData(input)
    if (request.requireChargingIdle) {
      builder.setConstraints(
        Constraints.Builder()
          .setRequiresCharging(true)
          .setRequiresDeviceIdle(true)
          .build(),
      )
    } else {
      builder.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
    }
    val policy = if (unfinished.any { it.id == request.originWorkId }) {
      ExistingWorkPolicy.APPEND_OR_REPLACE
    } else {
      ExistingWorkPolicy.KEEP
    }

    logcat(LogPriority.DEBUG) {
      "Scheduling quota retry sync: unique=$uniqueName, policy=$policy, mode=${request.syncMode}, " +
        "delayMs=$clampedDelayMillis, rescheduleObserver=false, " +
        "ensureObserver=${input.getBoolean(IndexWorker.INPUT_ENSURE_OBSERVER, false)}, " +
        "requireChargingIdle=${request.requireChargingIdle}"
    }
    workManager.enqueueUniqueWork(uniqueName, policy, builder.build()).result.get()
  }

  private fun enqueueEnsureMediaStoreObserver() {
    logcat(LogPriority.DEBUG) { "Ensuring MediaStore observer sync (KEEP)" }
    WorkManager.getInstance(context)
      .enqueueUniqueWork(UNIQUE_MEDIA_OBSERVER, ExistingWorkPolicy.KEEP, buildMediaStoreObserverRequest())
  }

  private fun enqueueRescheduleMediaStoreObserver() {
    logcat(LogPriority.DEBUG) { "Rescheduling MediaStore observer sync (APPEND_OR_REPLACE)" }
    WorkManager.getInstance(context)
      .enqueueUniqueWork(
        UNIQUE_MEDIA_OBSERVER,
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        buildMediaStoreObserverRequest(),
      )
  }

  private fun buildMediaStoreObserverRequest(): OneTimeWorkRequest {
    val constraints =
      Constraints.Builder()
        .addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)
        .setTriggerContentUpdateDelay(OBSERVER_UPDATE_DELAY_SECONDS, TimeUnit.SECONDS)
        .setTriggerContentMaxDelay(OBSERVER_MAX_DELAY_SECONDS, TimeUnit.SECONDS)
        .build()

    val input =
      Data.Builder()
        .putBoolean(IndexWorker.INPUT_RESCHEDULE_OBSERVER, true)
        .putString(IndexWorker.INPUT_SYNC_MODE, IndexSyncMode.IMMEDIATE.name)
        .build()

    return OneTimeWorkRequestBuilder<IndexWorker>()
      .setConstraints(constraints)
      .setInputData(input)
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
      .build()
  }

  companion object {
    const val UNIQUE_IMMEDIATE_SYNC = "semantic_index_immediate_sync"
    const val UNIQUE_MANUAL_FULL_SYNC = "semantic_index_manual_full_sync"
    const val UNIQUE_PERIODIC_SYNC = "semantic_index_periodic_sync"
    const val UNIQUE_MEDIA_OBSERVER = "semantic_index_media_observer"
    const val UNIQUE_QUOTA_RETRY = "semantic_index_quota_retry"
    const val UNIQUE_QUOTA_RETRY_FULL = "semantic_index_quota_retry_full"
    const val UNIQUE_QUOTA_RETRY_CONSTRAINED = "semantic_index_quota_retry_constrained"
    private const val PERIODIC_INTERVAL_HOURS = 12L
    private const val BACKOFF_DELAY_MINUTES = 15L
    private const val MIN_QUOTA_RETRY_DELAY_MS = 1_000L
    private const val OBSERVER_UPDATE_DELAY_SECONDS = 5L
    private const val OBSERVER_MAX_DELAY_SECONDS = 30L
  }
}
