package dev.bongballe.features.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat
import dev.bongballe.libs.base.buildOpenFileIntent as baseBuildOpenFileIntent
import dev.bongballe.libs.base.openAddToCalendar as baseOpenAddToCalendar
import dev.bongballe.libs.base.openFileNatively as baseOpenFileNatively
import dev.bongballe.libs.base.resolveMimeType as baseResolveMimeType

private const val LOG_TAG = "NativeFileActions"

suspend fun openFileNatively(
  context: Context,
  file: File,
  ioContext: CoroutineContext,
): Boolean = baseOpenFileNatively(context, file, ioContext)

suspend fun shareFileNatively(
  context: Context,
  file: File,
  ioContext: CoroutineContext,
): Boolean {
  val prepared = withContext(ioContext) {
    val uri = try {
      FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    } catch (e: IllegalArgumentException) {
      logcat(LOG_TAG, LogPriority.WARN) { "Failed to resolve FileProvider URI for share (${file.name}): ${e.asLog()}" }
      return@withContext null
    }
    uri to resolveMimeType(context, uri, file)
  } ?: return false
  val (uri, mimeType) = prepared
  val intent = Intent(Intent.ACTION_SEND).apply {
    type = mimeType
    putExtra(Intent.EXTRA_STREAM, uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  return try {
    context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
    logcat(LOG_TAG, LogPriority.INFO) { "Shared file natively: name=${file.name}, mimeType=$mimeType" }
    true
  } catch (e: ActivityNotFoundException) {
    logcat(LOG_TAG, LogPriority.WARN) { "No app found to share ${file.name} ($mimeType): ${e.asLog()}" }
    false
  }
}

suspend fun shareFilesNatively(
  context: Context,
  files: List<File>,
  ioContext: CoroutineContext,
): Boolean {
  if (files.isEmpty()) return false
  if (files.size == 1) return shareFileNatively(context, files.first(), ioContext)
  val prepared = withContext(ioContext) {
    val uris = ArrayList<Uri>(files.size)
    val mimeTypes = HashSet<String>()
    for (file in files) {
      val uri = try {
        FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
      } catch (e: IllegalArgumentException) {
        logcat(LOG_TAG, LogPriority.WARN) {
          "Failed to resolve FileProvider URI for multi-share (${file.name}): ${e.asLog()}"
        }
        return@withContext null
      }
      uris.add(uri)
      mimeTypes.add(resolveMimeType(context, uri, file))
    }
    uris to (mimeTypes.singleOrNull() ?: "*/*")
  } ?: return false
  val (uris, commonMime) = prepared
  val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
    type = commonMime
    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  return try {
    context.startActivity(Intent.createChooser(intent, "Share ${files.size} files"))
    logcat(LOG_TAG, LogPriority.INFO) { "Shared files natively: count=${files.size}, mimeType=$commonMime" }
    true
  } catch (e: ActivityNotFoundException) {
    logcat(LOG_TAG, LogPriority.WARN) {
      "No app found to share ${files.size} files ($commonMime): ${e.asLog()}"
    }
    false
  }
}

fun openAddToCalendar(context: Context, title: String, dueDateIso: String): Boolean =
  baseOpenAddToCalendar(context, title, dueDateIso)

internal fun buildOpenFileIntent(
  uri: Uri,
  mimeType: String,
  isActivityContext: Boolean,
): Intent = baseBuildOpenFileIntent(uri, mimeType, isActivityContext)

internal fun resolveMimeType(
  context: Context,
  uri: Uri,
  file: File,
): String = baseResolveMimeType(context, uri, file)
