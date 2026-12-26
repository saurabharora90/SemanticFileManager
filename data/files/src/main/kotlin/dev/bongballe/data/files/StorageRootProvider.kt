package dev.bongballe.data.files

import android.content.Context
import android.os.Environment
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File

interface StorageRootProvider {
  val externalStorageRoot: File
  val trashDirectory: File
}

@ContributesBinding(AppScope::class)
@Inject
internal class AndroidStorageRootProvider(private val context: Context) : StorageRootProvider {
  override val externalStorageRoot: File
    get() = Environment.getExternalStorageDirectory()

  override val trashDirectory: File
    get() = File(context.noBackupFilesDir, TRASH_DIR_NAME)

  private companion object {
    const val TRASH_DIR_NAME = "trash"
  }
}
