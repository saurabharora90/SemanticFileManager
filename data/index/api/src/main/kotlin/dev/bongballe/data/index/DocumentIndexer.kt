package dev.bongballe.data.index

import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexSyncMode
import kotlinx.coroutines.flow.StateFlow

interface IndexSyncTrigger {
  fun requestImmediateSync()
}

interface DocumentIndexer {
  val progress: StateFlow<IndexProgress>

  suspend fun sync(
    excludedRelativeDirs: Set<String> = emptySet(),
    nowEpochMillis: Long = System.currentTimeMillis(),
    syncMode: IndexSyncMode = IndexSyncMode.FULL,
    onProgress: (IndexProgress) -> Unit = {},
  ): IndexProgress.Completed

  /** Signals an in-flight sync to run one coalesced follow-up pass after finishing. */
  fun markPendingResync() = Unit

  suspend fun wipeIndex()
}
