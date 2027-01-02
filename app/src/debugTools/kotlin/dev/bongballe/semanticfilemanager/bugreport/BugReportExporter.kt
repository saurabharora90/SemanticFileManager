package dev.bongballe.semanticfilemanager.bugreport

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal data class ExportResult(val directoryLabel: String, val savedFileNames: List<String>)

internal interface DownloadsDestination {
  val directoryLabel: String
  fun writeFile(fileName: String, mimeType: String, bytes: ByteArray)
}

internal class MediaStoreDownloadsDestination(
  private val context: Context,
  private val subdir: String = DOWNLOADS_SUBDIR,
) : DownloadsDestination {

  override val directoryLabel: String = "Downloads/$subdir"

  override fun writeFile(fileName: String, mimeType: String, bytes: ByteArray) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
      put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
      put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$subdir")
      put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: throw IOException("MediaStore rejected insert for $fileName")

    try {
      val stream = resolver.openOutputStream(uri)
        ?: throw IOException("Unable to open output stream for $fileName")
      stream.use { out ->
        out.write(bytes)
        out.flush()
      }
      val readyValues = ContentValues().apply {
        put(MediaStore.MediaColumns.IS_PENDING, 0)
      }
      resolver.update(uri, readyValues, null, null)
    } catch (ce: CancellationException) {
      resolver.delete(uri, null, null)
      throw ce
    } catch (e: IOException) {
      resolver.delete(uri, null, null)
      throw e
    }
  }

  companion object {
    const val DOWNLOADS_SUBDIR = "SemanticFileManager-Reports"
  }
}

internal class BugReportExporter(
  private val context: Context,
  private val ioContext: CoroutineContext,
  private val downloadsDestination: DownloadsDestination = MediaStoreDownloadsDestination(context),
) {

  suspend fun saveToDownloads(
    draft: BugReportDraft,
    note: String,
    includeScreenshot: Boolean,
    includeLogs: Boolean,
  ): ExportResult = withContext(ioContext) {
    val saved = mutableListOf<String>()
    if (includeScreenshot && draft.screenshot != null) {
      downloadsDestination.writeFile(
        fileName = draft.screenshotFileName,
        mimeType = MIME_PNG,
        bytes = draft.screenshot.pngBytes,
      )
      saved.add(draft.screenshotFileName)
    }
    if (includeLogs) {
      val logBytes = BugReportCollector.formatBugReportLog(
        metadata = draft.metadata,
        note = note,
        appLogs = draft.appLogLines,
        systemLogcat = draft.systemLogcat,
        performanceSummary = draft.performanceSummary,
      ).toByteArray(Charsets.UTF_8)
      downloadsDestination.writeFile(
        fileName = draft.logFileName,
        mimeType = MIME_TEXT,
        bytes = logBytes,
      )
      saved.add(draft.logFileName)
    }
    logcat(LogPriority.INFO, tag = LOG_TAG) {
      "Saved bug report to ${downloadsDestination.directoryLabel}: files=$saved"
    }
    ExportResult(
      directoryLabel = downloadsDestination.directoryLabel,
      savedFileNames = saved,
    )
  }

  suspend fun prepareShareFiles(
    draft: BugReportDraft,
    note: String,
    includeScreenshot: Boolean,
    includeLogs: Boolean,
  ): List<File> = withContext(ioContext) {
    val rootDir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
    val reportDir = File(rootDir, draft.reportId).apply { mkdirs() }
    val files = mutableListOf<File>()

    try {
      if (includeScreenshot && draft.screenshot != null) {
        val pngFile = File(reportDir, draft.screenshotFileName)
        pngFile.writeBytes(draft.screenshot.pngBytes)
        files.add(pngFile)
      }
      if (includeLogs) {
        val logText = BugReportCollector.formatBugReportLog(
          metadata = draft.metadata,
          note = note,
          appLogs = draft.appLogLines,
          systemLogcat = draft.systemLogcat,
          performanceSummary = draft.performanceSummary,
        )
        val logFile = File(reportDir, draft.logFileName)
        logFile.writeText(logText, Charsets.UTF_8)
        files.add(logFile)
      }
      pruneOldReports(rootDir, keepCount = MAX_CACHED_REPORTS)
      files
    } catch (e: IOException) {
      logcat(LogPriority.ERROR, tag = LOG_TAG) { "Failed to stage bug report share files: ${e.asLog()}" }
      reportDir.deleteRecursively()
      throw e
    }
  }

  fun createShareIntent(
    files: List<File>,
    note: String,
  ): Intent {
    require(files.isNotEmpty()) { "createShareIntent requires at least one file." }
    val authority = "${context.packageName}.bugreport.provider"
    val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(context, authority, it) })
    val subject = "Semantic File Manager Bug Report"
    val mimeType = if (files.size == 1) mimeTypeFor(files.first().name) else "*/*"

    val sendIntent = if (uris.size == 1) {
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uris.first())
      }
    } else {
      Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = mimeType
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
      }
    }.apply {
      putExtra(Intent.EXTRA_SUBJECT, subject)
      if (note.isNotBlank()) {
        putExtra(Intent.EXTRA_TEXT, note.trim())
      }
      clipData = ClipData.newUri(context.contentResolver, subject, uris.first()).apply {
        uris.drop(1).forEach { uri -> addItem(ClipData.Item(uri)) }
      }
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    return Intent.createChooser(sendIntent, "Share bug report")
  }

  private fun pruneOldReports(rootDir: File, keepCount: Int) {
    val subdirs = rootDir.listFiles()?.filter { it.isDirectory }
      ?.sortedByDescending { it.lastModified() }
      .orEmpty()
    subdirs.drop(keepCount).forEach { oldDir -> oldDir.deleteRecursively() }
  }

  private fun mimeTypeFor(fileName: String): String =
    if (fileName.endsWith(".png")) MIME_PNG else MIME_TEXT

  companion object {
    const val CACHE_SUBDIR = "bug_reports"
    const val MAX_CACHED_REPORTS = 5
    private const val LOG_TAG = "BugReportExporter"
    private const val MIME_PNG = "image/png"
    private const val MIME_TEXT = "text/plain"
  }
}
