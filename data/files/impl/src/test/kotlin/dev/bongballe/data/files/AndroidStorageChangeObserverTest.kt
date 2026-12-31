package dev.bongballe.data.files

import android.content.ContentResolver
import android.os.FileObserver
import android.provider.MediaStore
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class AndroidStorageChangeObserverTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private lateinit var contentResolver: ContentResolver
  private lateinit var watchedDir: File

  @Before
  fun setUp() {
    contentResolver = RuntimeEnvironment.getApplication().contentResolver
    watchedDir = tempFolder.newFolder("Screenshots")
  }

  @Test
  fun shouldEmitDirectoryEvent_filtersMutationsSelfEventsOverflowAndDotfiles() {
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.CREATE, "shot.png")).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.DELETE, "shot.png")).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.MOVED_FROM, "shot.png")).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.MOVED_TO, "shot.png")).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.CLOSE_WRITE, "shot.png")).isTrue()
    assertThat(
      AndroidStorageChangeObserver.shouldEmitDirectoryEvent(IN_ISDIR or FileObserver.CREATE, "NewFolder"),
    ).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.DELETE_SELF, null)).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.MOVE_SELF, null)).isTrue()
    assertThat(
      AndroidStorageChangeObserver.shouldEmitDirectoryEvent(AndroidStorageChangeObserver.IN_Q_OVERFLOW, null),
    ).isTrue()
    assertThat(
      AndroidStorageChangeObserver.shouldEmitDirectoryEvent(AndroidStorageChangeObserver.IN_IGNORED, null),
    ).isTrue()
    assertThat(AndroidStorageChangeObserver.isWatchInvalidatingEvent(FileObserver.DELETE_SELF)).isTrue()
    assertThat(AndroidStorageChangeObserver.isWatchInvalidatingEvent(FileObserver.MOVE_SELF)).isTrue()
    assertThat(AndroidStorageChangeObserver.isWatchInvalidatingEvent(AndroidStorageChangeObserver.IN_IGNORED)).isTrue()
    assertThat(AndroidStorageChangeObserver.isWatchInvalidatingEvent(FileObserver.CREATE)).isFalse()
    assertThat(AndroidStorageChangeObserver.isWatchInvalidatingEvent(FileObserver.DELETE)).isFalse()
    assertThat(AndroidStorageChangeObserver.isWatchInvalidatingEvent(FileObserver.MOVED_TO)).isFalse()
    assertThat(
      AndroidStorageChangeObserver.isWatchInvalidatingEvent(AndroidStorageChangeObserver.IN_Q_OVERFLOW),
    ).isFalse()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.CREATE, null)).isTrue()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.CREATE, "")).isTrue()

    // Non-mutating reads and noisy write chunks should be ignored.
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.OPEN, "shot.png")).isFalse()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.ACCESS, "shot.png")).isFalse()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.CLOSE_NOWRITE, "shot.png")).isFalse()
    assertThat(AndroidStorageChangeObserver.shouldEmitDirectoryEvent(FileObserver.MODIFY, "shot.png")).isFalse()

    // Pending hidden files should stay suppressed until renamed to a visible filename.
    assertThat(
      AndroidStorageChangeObserver.shouldEmitDirectoryEvent(
        FileObserver.CREATE,
        ".pending-123-Screenshot.png",
      ),
    ).isFalse()
    assertThat(
      AndroidStorageChangeObserver.shouldEmitDirectoryEvent(
        FileObserver.CLOSE_WRITE,
        ".pending-123-Screenshot.png",
      ),
    ).isFalse()
    assertThat(
      AndroidStorageChangeObserver.shouldEmitDirectoryEvent(
        FileObserver.MOVED_TO,
        "Screenshot_2026.png",
      ),
    ).isTrue()
  }

  @Test
  fun isRelevantMediaStoreUri_acceptsExternalAndNullAndRejectsInternal() {
    assertThat(AndroidStorageChangeObserver.isRelevantMediaStoreUri(null)).isTrue()
    assertThat(AndroidStorageChangeObserver.isRelevantMediaStoreUri(MediaStore.AUTHORITY_URI)).isTrue()
    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
    ).isTrue()
    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
      ),
    ).isTrue()
    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
      ),
    ).isTrue()
    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri("content://media/external/images/media/42".toUri()),
    ).isTrue()
    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri("content://media/external/file/99".toUri()),
    ).isTrue()

    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri(MediaStore.Images.Media.INTERNAL_CONTENT_URI),
    ).isFalse()
    assertThat(
      AndroidStorageChangeObserver.isRelevantMediaStoreUri(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_INTERNAL),
      ),
    ).isFalse()
  }

  @Test
  fun observeDirectoryChanges_startsFiltersEventsAndStopsOnCancel(): Unit = runBlocking {
    var started = false
    var stopped = false
    lateinit var callback: (Int, String?) -> Unit
    val observer = AndroidStorageChangeObserver(
      contentResolver = contentResolver,
      ioContext = Dispatchers.Unconfined,
      directoryWatchFactory = { _, onEvent ->
        callback = onEvent
        object : DirectoryWatchHandle {
          override fun start() {
            started = true
          }

          override fun stop() {
            stopped = true
          }
        }
      },
    )

    val emissions = mutableListOf<Unit>()
    val job = launch(Dispatchers.Unconfined) {
      observer.observeDirectoryChanges(watchedDir).collect { emissions.add(it) }
    }

    assertThat(started).isTrue()
    assertThat(stopped).isFalse()

    // Ignored events do not trigger emissions.
    callback(FileObserver.OPEN, "Screenshot_1.png")
    callback(FileObserver.MODIFY, "Screenshot_1.png")
    callback(FileObserver.CREATE, ".pending-99-Screenshot_1.png")
    assertThat(emissions).isEmpty()

    // Visible mutations emit.
    callback(FileObserver.MOVED_TO, "Screenshot_1.png")
    assertThat(emissions).hasSize(1)

    job.cancel()
    assertThat(stopped).isTrue()
  }

  @Test
  fun observeDirectoryChanges_skipsNonExistentDirectoryAndHandlesSecurityException(): Unit = runBlocking {
    var startCalled = false
    val nonDirObserver = AndroidStorageChangeObserver(
      contentResolver = contentResolver,
      ioContext = Dispatchers.Unconfined,
      directoryWatchFactory = { _, _ ->
        object : DirectoryWatchHandle {
          override fun start() {
            startCalled = true
          }

          override fun stop() = Unit
        }
      },
    )

    val missingDir = File(watchedDir, "does_not_exist")
    assertThat(nonDirObserver.observeDirectoryChanges(missingDir).toList()).isEmpty()
    assertThat(startCalled).isFalse()

    var stopCalled = false
    val deniedObserver = AndroidStorageChangeObserver(
      contentResolver = contentResolver,
      ioContext = Dispatchers.Unconfined,
      directoryWatchFactory = { _, _ ->
        object : DirectoryWatchHandle {
          override fun start(): Unit = throw SecurityException("denied")

          override fun stop() {
            stopCalled = true
          }
        }
      },
    )

    assertThat(deniedObserver.observeDirectoryChanges(watchedDir).toList()).isEmpty()
    assertThat(stopCalled).isFalse()
  }

  @Test
  fun observeExternalStorageChanges_filtersVolumesAndUnregistersOnCancel(): Unit = runBlocking {
    val shadowResolver = Shadows.shadowOf(contentResolver)
    val observer = AndroidStorageChangeObserver(
      contentResolver = contentResolver,
      ioContext = Dispatchers.Unconfined,
      directoryWatchFactory = { _, _ ->
        object : DirectoryWatchHandle {
          override fun start() = Unit
          override fun stop() = Unit
        }
      },
    )

    val emissions = mutableListOf<Unit>()
    val job = launch(Dispatchers.Unconfined) {
      observer.observeExternalStorageChanges().collect { emissions.add(it) }
    }

    assertThat(shadowResolver.getContentObservers(MediaStore.AUTHORITY_URI)).hasSize(1)

    // Internal volume updates are ignored.
    contentResolver.notifyChange(MediaStore.Images.Media.INTERNAL_CONTENT_URI, null)
    ShadowLooper.idleMainLooper()
    assertThat(emissions).isEmpty()

    // External media URIs emit.
    contentResolver.notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null)
    ShadowLooper.idleMainLooper()
    assertThat(emissions).hasSize(1)

    // External primary volume URIs emit.
    contentResolver.notifyChange(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), null)
    ShadowLooper.idleMainLooper()
    assertThat(emissions).hasSize(2)

    job.cancel()
    assertThat(shadowResolver.getContentObservers(MediaStore.AUTHORITY_URI)).isEmpty()
  }

  @Test
  fun observeDirectoryChanges_emitsAndClosesOnWatchInvalidatingEvents(): Unit = runBlocking {
    val events = listOf(
      FileObserver.DELETE_SELF,
      FileObserver.MOVE_SELF,
      AndroidStorageChangeObserver.IN_IGNORED,
    )
    for (event in events) {
      var stopCalled = false
      lateinit var callback: (Int, String?) -> Unit
      val observer = AndroidStorageChangeObserver(
        contentResolver = contentResolver,
        ioContext = Dispatchers.Unconfined,
        directoryWatchFactory = { _, onEvent ->
          callback = onEvent
          object : DirectoryWatchHandle {
            override fun start() = Unit

            override fun stop() {
              stopCalled = true
            }
          }
        },
      )

      val emissions = mutableListOf<Unit>()
      val job = launch(Dispatchers.Unconfined) {
        observer.observeDirectoryChanges(watchedDir).collect { emissions.add(it) }
      }
      assertThat(job.isActive).isTrue()

      callback(event, null)

      assertThat(emissions).hasSize(1)
      assertThat(job.isCompleted).isTrue()
      assertThat(stopCalled).isTrue()
    }
  }

  @Test
  fun observeExternalStorageChanges_handlesBatchUriNotifications(): Unit = runBlocking {
    val shadowResolver = Shadows.shadowOf(contentResolver)
    val observer = AndroidStorageChangeObserver(
      contentResolver = contentResolver,
      ioContext = Dispatchers.Unconfined,
      directoryWatchFactory = { _, _ ->
        object : DirectoryWatchHandle {
          override fun start() = Unit
          override fun stop() = Unit
        }
      },
    )

    val emissions = mutableListOf<Unit>()
    val job = launch(Dispatchers.Unconfined) {
      observer.observeExternalStorageChanges().collect { emissions.add(it) }
    }
    val registered = shadowResolver.getContentObservers(MediaStore.AUTHORITY_URI).single()

    // Empty batch emits conservatively.
    registered.dispatchChange(false, emptyList(), 0)
    ShadowLooper.idleMainLooper()
    assertThat(emissions).hasSize(1)

    // Internal-only batch is ignored.
    registered.dispatchChange(
      false,
      listOf(
        MediaStore.Images.Media.INTERNAL_CONTENT_URI,
        MediaStore.Files.getContentUri(MediaStore.VOLUME_INTERNAL),
      ),
      0,
    )
    ShadowLooper.idleMainLooper()
    assertThat(emissions).hasSize(1)

    // Mixed internal + external batch emits.
    registered.dispatchChange(
      false,
      listOf(
        MediaStore.Images.Media.INTERNAL_CONTENT_URI,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
      ),
      0,
    )
    ShadowLooper.idleMainLooper()
    assertThat(emissions).hasSize(2)

    job.cancel()
    assertThat(shadowResolver.getContentObservers(MediaStore.AUTHORITY_URI)).isEmpty()
  }

  private companion object {
    const val IN_ISDIR = 0x40000000
  }
}
