package dev.bongballe.data.index

import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.ScanRoot
import kotlinx.coroutines.flow.StateFlow

interface DocumentIndexer {
  val progress: StateFlow<IndexProgress>

  suspend fun sync(
    roots: Set<ScanRoot> = ScanRoot.entries.toSet(),
    excludedRelativeDirs: Set<String> = emptySet(),
    nowEpochMillis: Long = System.currentTimeMillis(),
    mediaStoreVersion: String? = null,
    mediaStoreGeneration: Long = 0L,
  ): IndexProgress.Completed

  suspend fun wipeIndex()
}
