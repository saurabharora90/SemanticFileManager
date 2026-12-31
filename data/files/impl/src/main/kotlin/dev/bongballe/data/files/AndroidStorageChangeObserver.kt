package dev.bongballe.data.files

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.FileObserver
import android.provider.MediaStore
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal interface DirectoryWatchHandle {
  fun start()
  fun stop()
}

/**
 * Android [StorageChangeObserver] combining a directory-scoped [FileObserver] for direct POSIX
 * mutations with a [MediaStore] [ContentObserver] for media writes (such as SystemUI screenshots)
 * that may update lowerfs behind FUSE without firing inotify events.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidStorageChangeObserver
internal constructor(
  private val contentResolver: ContentResolver,
  private val ioContext: CoroutineContext,
  private val directoryWatchFactory: (File, (Int, String?) -> Unit) -> DirectoryWatchHandle,
) : StorageChangeObserver {

  @Inject
  constructor(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    contentResolver = context.contentResolver,
    ioContext = ioContext,
    directoryWatchFactory = ::createFileObserverHandle,
  )

  override fun observeDirectoryChanges(directory: File): Flow<Unit> =
    callbackFlow {
      if (!directory.isDirectory) {
        logcat(LogPriority.DEBUG) { "Skipping directory watch for non-directory: ${directory.name}" }
        close()
        return@callbackFlow
      }
      val handle = directoryWatchFactory(directory) { event, path ->
        if (shouldEmitDirectoryEvent(event, path)) {
          trySend(Unit)
        }
        if (isWatchInvalidatingEvent(event)) {
          close()
        }
      }
      try {
        handle.start()
      } catch (e: SecurityException) {
        logcat(LogPriority.WARN) { "Directory watch denied for ${directory.name}: ${e.asLog()}" }
        close()
        return@callbackFlow
      }
      awaitClose { handle.stop() }
    }
      .conflate()
      .flowOn(ioContext)

  override fun observeExternalStorageChanges(): Flow<Unit> =
    callbackFlow {
      val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
          if (isRelevantMediaStoreUri(uri)) {
            trySend(Unit)
          }
        }

        override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
          if (uris.isEmpty() || uris.any(::isRelevantMediaStoreUri)) {
            trySend(Unit)
          }
        }
      }
      try {
        contentResolver.registerContentObserver(MediaStore.AUTHORITY_URI, true, observer)
      } catch (e: SecurityException) {
        logcat(LogPriority.WARN) { "MediaStore observer registration denied: ${e.asLog()}" }
        close()
        return@callbackFlow
      }
      awaitClose { contentResolver.unregisterContentObserver(observer) }
    }
      .conflate()
      .flowOn(ioContext)

  internal companion object {
    internal const val IN_Q_OVERFLOW = 0x4000
    internal const val IN_IGNORED = 0x8000
    internal const val DIRECTORY_EVENT_MASK =
      FileObserver.CREATE or
        FileObserver.DELETE or
        FileObserver.DELETE_SELF or
        FileObserver.MOVED_FROM or
        FileObserver.MOVED_TO or
        FileObserver.MOVE_SELF or
        FileObserver.CLOSE_WRITE

    private fun createFileObserverHandle(
      directory: File,
      onEvent: (Int, String?) -> Unit,
    ): DirectoryWatchHandle {
      val observer = object : FileObserver(directory, DIRECTORY_EVENT_MASK) {
        override fun onEvent(event: Int, path: String?) {
          onEvent(event, path)
        }
      }
      return object : DirectoryWatchHandle {
        override fun start() {
          observer.startWatching()
        }

        override fun stop() {
          observer.stopWatching()
        }
      }
    }

    internal fun isWatchInvalidatingEvent(event: Int): Boolean =
      (event and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF or IN_IGNORED)) != 0

    internal fun shouldEmitDirectoryEvent(event: Int, path: String?): Boolean {
      if ((event and (IN_Q_OVERFLOW or IN_IGNORED)) != 0) return true
      val matched = event and DIRECTORY_EVENT_MASK
      if (matched == 0) return false
      if ((matched and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF)) != 0) return true
      if (path.isNullOrEmpty()) return true
      return !path.startsWith(".")
    }

    internal fun isRelevantMediaStoreUri(uri: Uri?): Boolean {
      if (uri == null) return true
      val volumeSegment = uri.pathSegments.firstOrNull() ?: return true
      return volumeSegment != MediaStore.VOLUME_INTERNAL
    }
  }
}
