package dev.bongballe.data.files

import android.os.Environment
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File

/**
 * Provides external shared storage root and a hidden app-managed trash directory on the **same**
 * mount (`.semantic_file_manager_trash`) so trash/restore uses atomic `renameTo` without
 * cross-mount copy overhead and survives app-data clears.
 */
@ContributesBinding(AppScope::class)
@Inject
class AndroidStorageRootProvider : StorageRootProvider {
  override val externalStorageRoot: File
    get() = Environment.getExternalStorageDirectory()

  override val trashDirectory: File
    get() = File(externalStorageRoot, TRASH_DIR_NAME)

  internal companion object {
    const val TRASH_DIR_NAME = ".semantic_file_manager_trash"
  }
}
