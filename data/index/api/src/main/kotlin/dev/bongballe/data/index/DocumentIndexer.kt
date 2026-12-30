package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.UserPreferences
import kotlinx.coroutines.flow.StateFlow

interface IndexSyncTrigger {
  fun requestImmediateSync()
  fun requestFullSync() = Unit
}

interface DocumentIndexer {
  val progress: StateFlow<IndexProgress>

  suspend fun sync(
    excludedRelativeDirs: Set<String> = emptySet(),
    nowEpochMillis: Long = System.currentTimeMillis(),
    syncMode: IndexSyncMode = IndexSyncMode.FULL,
    ocrEnabled: Boolean = true,
    preferencesProvider: (suspend () -> UserPreferences)? = null,
    clockMillis: (() -> Long)? = null,
    onProgress: (IndexProgress) -> Unit = {},
  ): IndexProgress.Completed

  /** Signals an in-flight sync to run one coalesced follow-up pass after finishing. */
  fun markPendingResync(mode: IndexSyncMode = IndexSyncMode.IMMEDIATE) = Unit

  /** Returns persisted document metadata without loading document vectors. */
  suspend fun getIndexedMetadata(): List<DocumentMetadata> = emptyList()

  suspend fun getStats(): IndexStats = IndexStats()

  suspend fun wipeIndex()
}
