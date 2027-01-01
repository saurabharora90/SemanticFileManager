package dev.bongballe.libs.base

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
class NativeDocumentIntentsTest {

  @Test
  fun buildOpenFileIntent_usesDirectActionViewWithoutChooserAndAddsNewTaskOnlyForNonActivity() {
    val uri = "content://dev.bongballe.semanticfilemanager.provider/files/report.pdf".toUri()
    val activityIntent = buildOpenFileIntent(uri, "application/pdf", isActivityContext = true)
    assertThat(activityIntent.action).isEqualTo(Intent.ACTION_VIEW)
    assertThat(activityIntent.action).isNotEqualTo(Intent.ACTION_CHOOSER)
    assertThat(activityIntent.data).isEqualTo(uri)
    assertThat(activityIntent.type).isEqualTo("application/pdf")
    assertThat(activityIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
    assertThat(activityIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isEqualTo(0)

    val appIntent = buildOpenFileIntent(uri, "application/pdf", isActivityContext = false)
    assertThat(appIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
  }

  @Test
  fun resolveMimeType_fallsBackToMimeTypeMapWhenProviderReturnsOctetStream() {
    val baseApp = RuntimeEnvironment.getApplication()
    val octetStreamProvider = object : ContentProvider() {
      override fun onCreate(): Boolean = true
      override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
      ): Cursor? = null

      override fun getType(uri: Uri): String = "application/octet-stream"
      override fun insert(uri: Uri, values: ContentValues?): Uri? = null
      override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
      override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
      ): Int = 0
    }
    ShadowContentResolver.registerProviderInternal("example", octetStreamProvider)
    val pdfUri = "content://example/report.pdf".toUri()
    val resolved = resolveMimeType(baseApp, pdfUri, File("Download/Lease_2027.pdf"))
    assertThat(resolved).isEqualTo("application/pdf")
  }

  @Test
  fun buildAddToCalendarIntent_populatesAllDayEventAndRejectsInvalidDates() {
    val intent = buildAddToCalendarIntent(
      title = "Rent payment due",
      dueDateIso = "2027-03-15",
      zoneId = ZoneOffset.UTC,
      isActivityContext = false,
      description = "Lease renewal invoice",
    )
    assertThat(intent).isNotNull()
    requireNotNull(intent)
    assertThat(intent.action).isEqualTo(Intent.ACTION_INSERT)
    assertThat(intent.data).isEqualTo(CalendarContract.Events.CONTENT_URI)
    assertThat(intent.getStringExtra(CalendarContract.Events.TITLE)).isEqualTo("Rent payment due")
    assertThat(intent.getStringExtra(CalendarContract.Events.DESCRIPTION)).isEqualTo("Lease renewal invoice")
    assertThat(intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)).isTrue()
    assertThat(intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L))
      .isEqualTo(LocalDate.of(2027, 3, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    assertThat(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)

    val invalid = buildAddToCalendarIntent(title = "Bad", dueDateIso = "not-a-date", zoneId = ZoneOffset.UTC)
    assertThat(invalid).isNull()
  }

  @Test
  fun isInsideTrashDirectory_checksCanonicalSegmentsAndBlocksOpenFileNatively(): Unit = runBlocking {
    val root = Files.createTempDirectory("sfm_intents_test").toFile()
    try {
      val trashDir = File(root, ".semantic_file_manager_trash").apply { mkdirs() }
      val directTrashFile = File(trashDir, "secret.pdf").apply { writeText("trash") }
      val nestedTrashFile = File(trashDir, "nested/sub/doc.txt").apply {
        parentFile?.mkdirs()
        writeText("nested")
      }
      val traversalTrashFile = File(root, "Download/../.semantic_file_manager_trash/secret.pdf")
      val lookalikeDir = File(root, "notes_.semantic_file_manager_trash_backup").apply { mkdirs() }
      val lookalikeFile = File(lookalikeDir, "ok.pdf").apply { writeText("safe") }
      val normalFile = File(root, "Download/report.pdf").apply {
        parentFile?.mkdirs()
        writeText("safe")
      }

      assertThat(isInsideTrashDirectory(directTrashFile)).isTrue()
      assertThat(isInsideTrashDirectory(nestedTrashFile)).isTrue()
      assertThat(isInsideTrashDirectory(traversalTrashFile)).isTrue()
      assertThat(isInsideTrashDirectory(lookalikeFile)).isFalse()
      assertThat(isInsideTrashDirectory(normalFile)).isFalse()

      val opened = openFileNatively(
        context = RuntimeEnvironment.getApplication(),
        file = directTrashFile,
        ioContext = Dispatchers.Unconfined,
      )
      assertThat(opened).isFalse()
    } finally {
      root.deleteRecursively()
    }
  }
}
