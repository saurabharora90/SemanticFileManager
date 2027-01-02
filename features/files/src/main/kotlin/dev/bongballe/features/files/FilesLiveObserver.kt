package dev.bongballe.features.files

import dev.bongballe.data.files.StorageChangeObserver
import dev.bongballe.data.files.StorageRootProvider
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Coordinates live directory, folder-picker, and external MediaStore change observation while
 * [subscriptionCount] has active UI collectors, using [SharingStarted.WhileSubscribed] for
 * configuration-change grace handling.
 */
internal class FilesLiveObserver(
  private val storageRootProvider: StorageRootProvider,
  private val storageChangeObserver: StorageChangeObserver,
  private val liveDirectoryRefreshDelayMillis: Long,
  private val liveScanRefreshDelayMillis: Long,
  private val liveSubscriptionStopTimeoutMillis: Long,
  private val activeLens: () -> FilesLens,
  private val directoryState: () -> RawDirectoryState,
  private val pickerDirectory: () -> File?,
  private val onRefresh: () -> Unit,
  private val onReloadActiveSurface: suspend () -> Unit,
  private val onReloadScannedBuckets: suspend () -> Unit,
) {
  private val watchGenerations = AtomicLong(0L)
  private val watchedDirectory = MutableStateFlow<DirectoryWatchTarget?>(null)
  private val directoryWatchActive = AtomicBoolean(false)
  private val watchedFolderPickerDirectory = MutableStateFlow<DirectoryWatchTarget?>(null)
  private val folderPickerWatchActive = AtomicBoolean(false)
  private val pendingScanRefreshOnLensExit = AtomicBoolean(false)

  fun start(scope: CoroutineScope, subscriptionCount: StateFlow<Int>) {
    scope.launch {
      var hasObservedSubscribers = false
      var activeObserverJob: Job? = null
      SharingStarted.WhileSubscribed(
        stopTimeoutMillis = liveSubscriptionStopTimeoutMillis.coerceAtLeast(0L),
        replayExpirationMillis = 0L,
      )
        .command(subscriptionCount)
        .collect { command ->
          when (command) {
            SharingCommand.START -> {
              if (activeObserverJob == null) {
                if (hasObservedSubscribers) {
                  onRefresh()
                }
                hasObservedSubscribers = true
                activeObserverJob = launch { collectLiveStorageChanges() }
              }
            }
            SharingCommand.STOP,
            SharingCommand.STOP_AND_RESET_REPLAY_CACHE,
            -> {
              activeObserverJob?.cancel()
              activeObserverJob = null
            }
          }
        }
    }
  }

  fun consumePendingScanRefresh(): Boolean = pendingScanRefreshOnLensExit.getAndSet(false)

  fun clearPendingScanRefresh() {
    pendingScanRefreshOnLensExit.set(false)
  }

  fun syncWatchedDirectory(rearmIfInactive: Boolean = false) {
    val desired = when {
      activeLens() == FilesLens.TRASH -> storageRootProvider.trashDirectory
      directoryState().isLoaded -> directoryState().directory
      else -> null
    }
    updateWatchTarget(watchedDirectory, directoryWatchActive, desired, rearmIfInactive)
    syncWatchedFolderPickerDirectory()
  }

  fun syncWatchedFolderPickerDirectory(rearmIfInactive: Boolean = false) {
    val mainDir = watchedDirectory.value?.directory
    val pickerDir = pickerDirectory()?.takeIf { it != mainDir }
    updateWatchTarget(watchedFolderPickerDirectory, folderPickerWatchActive, pickerDir, rearmIfInactive)
  }

  private fun updateWatchTarget(
    targetFlow: MutableStateFlow<DirectoryWatchTarget?>,
    activeFlag: AtomicBoolean,
    desired: File?,
    rearmIfInactive: Boolean,
  ) {
    val current = targetFlow.value
    when {
      desired == null && current != null -> targetFlow.value = null
      desired != null && (
        current == null || current.directory != desired || (rearmIfInactive && !activeFlag.get())
        ) -> {
        targetFlow.value = DirectoryWatchTarget(
          directory = desired,
          generation = watchGenerations.incrementAndGet(),
        )
      }
    }
  }

  private suspend fun collectLiveStorageChanges() = coroutineScope {
    val fastRefreshSignals = Channel<Unit>(Channel.CONFLATED)
    val scanRefreshSignals = Channel<Unit>(Channel.CONFLATED)

    launch { watchDirectoryTarget(watchedDirectory, directoryWatchActive, fastRefreshSignals, scanRefreshSignals) }
    launch {
      watchDirectoryTarget(
        watchedFolderPickerDirectory,
        folderPickerWatchActive,
        fastRefreshSignals,
        scanRefreshSignals,
      )
    }
    launch {
      storageChangeObserver.observeExternalStorageChanges().collect {
        if (activeLens() == FilesLens.TRASH) {
          pendingScanRefreshOnLensExit.set(true)
        } else {
          fastRefreshSignals.trySend(Unit)
          scanRefreshSignals.trySend(Unit)
        }
      }
    }
    launchDebouncedSignal(fastRefreshSignals, liveDirectoryRefreshDelayMillis, onReloadActiveSurface)
    launchDebouncedSignal(scanRefreshSignals, liveScanRefreshDelayMillis, onReloadScannedBuckets)
  }

  private suspend fun watchDirectoryTarget(
    targetFlow: MutableStateFlow<DirectoryWatchTarget?>,
    activeFlag: AtomicBoolean,
    fastRefreshSignals: Channel<Unit>,
    scanRefreshSignals: Channel<Unit>,
  ) {
    targetFlow.collectLatest { target ->
      if (target == null) {
        activeFlag.set(false)
        return@collectLatest
      }
      var sawEvent = false
      activeFlag.set(true)
      try {
        storageChangeObserver.observeDirectoryChanges(target.directory).collect {
          sawEvent = true
          fastRefreshSignals.trySend(Unit)
          if (activeLens() != FilesLens.TRASH) {
            scanRefreshSignals.trySend(Unit)
          }
        }
      } finally {
        if (targetFlow.value == target) {
          activeFlag.set(false)
        }
      }
      if (sawEvent) {
        fastRefreshSignals.trySend(Unit)
      }
    }
  }

  private fun CoroutineScope.launchDebouncedSignal(
    channel: Channel<Unit>,
    delayMillis: Long,
    action: suspend () -> Unit,
  ) {
    launch {
      while (true) {
        channel.receive()
        if (delayMillis > 0L) {
          delay(delayMillis)
        }
        channel.tryReceive()
        action()
      }
    }
  }

  private data class DirectoryWatchTarget(val directory: File, val generation: Long)
}
