package dev.bongballe.semanticfilemanager.work

import android.content.Context
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Schedules on-device indexing jobs:
 * - Immediate one-off sync (on-demand or after granting storage permission)
 * - `MediaStore` content-URI trigger to react to newly downloaded/saved files
 * - Overnight periodic safety-net sync (charging + battery not low)
 */
object IndexWorkScheduler {

  const val WORK_IMMEDIATE_SYNC = "semantic_index_immediate_sync"
  const val WORK_MEDIASTORE_OBSERVER = "semantic_index_mediastore_observer"
  const val WORK_OVERNIGHT_MAINTENANCE = "semantic_index_overnight_maintenance"

  fun scheduleImmediateSync(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
      WORK_IMMEDIATE_SYNC,
      ExistingWorkPolicy.KEEP,
      buildImmediateRequest(),
    )
  }

  fun scheduleMediaStoreObserver(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
      WORK_MEDIASTORE_OBSERVER,
      ExistingWorkPolicy.REPLACE,
      buildMediaStoreObserverRequest(),
    )
  }

  fun scheduleOvernightMaintenance(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
      WORK_OVERNIGHT_MAINTENANCE,
      ExistingPeriodicWorkPolicy.KEEP,
      buildOvernightMaintenanceRequest(),
    )
  }

  internal fun buildImmediateRequest(): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<IndexWorker>()
      .setInputData(workDataOf(IndexWorker.KEY_PURGE_EXPIRED_TRASH to false))
      .build()

  internal fun buildMediaStoreObserverRequest(): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<IndexWorker>()
      .setConstraints(mediaStoreObserverConstraints())
      .setInputData(workDataOf(IndexWorker.KEY_RESCHEDULE_OBSERVER to true))
      .build()

  internal fun buildOvernightMaintenanceRequest(): PeriodicWorkRequest =
    PeriodicWorkRequestBuilder<IndexWorker>(MAINTENANCE_INTERVAL_HOURS, TimeUnit.HOURS)
      .setConstraints(overnightMaintenanceConstraints())
      .setInputData(workDataOf(IndexWorker.KEY_PURGE_EXPIRED_TRASH to true))
      .build()

  internal fun mediaStoreObserverConstraints(): Constraints =
    Constraints.Builder()
      .addContentUriTrigger(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true)
      .setTriggerContentUpdateDelay(CONTENT_TRIGGER_UPDATE_DELAY_SECONDS, TimeUnit.SECONDS)
      .setTriggerContentMaxDelay(CONTENT_TRIGGER_MAX_DELAY_SECONDS, TimeUnit.SECONDS)
      .build()

  internal fun overnightMaintenanceConstraints(): Constraints =
    Constraints.Builder()
      .setRequiresCharging(true)
      .setRequiresBatteryNotLow(true)
      .build()

  private const val CONTENT_TRIGGER_UPDATE_DELAY_SECONDS = 10L
  private const val CONTENT_TRIGGER_MAX_DELAY_SECONDS = 60L
  private const val MAINTENANCE_INTERVAL_HOURS = 24L
}
