package dev.bongballe.data.files

import java.io.File
import kotlinx.coroutines.flow.Flow

/**
 * Observes external filesystem and media-store mutations as cold flows.
 *
 * Underlying OS watchers are registered only while collected and unregistered immediately on
 * cancellation.
 */
interface StorageChangeObserver {
  /**
   * Emits when direct children of [directory] are created, finalized (`CLOSE_WRITE`), renamed/moved,
   * or deleted, or when [directory] itself is moved or deleted.
   */
  fun observeDirectoryChanges(directory: File): Flow<Unit>

  /**
   * Emits when external shared storage metadata changes via MediaStore (catching media writes
   * such as screenshots that may bypass FUSE inotify events).
   */
  fun observeExternalStorageChanges(): Flow<Unit>
}
