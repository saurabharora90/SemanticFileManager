package dev.bongballe.features.files

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

private const val LOG_TAG = "NativeFileActions"
private const val GENERIC_BINARY_MIME = "application/octet-stream"

suspend fun openFileNatively(
  context: Context,
  file: File,
  ioContext: CoroutineContext,
): Boolean {
  val prepared = withContext(ioContext) {
    val uri = try {
      FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    } catch (e: IllegalArgumentException) {
      logcat(LOG_TAG, LogPriority.WARN) { "Failed to resolve FileProvider URI for open (${file.name}): ${e.asLog()}" }
      return@withContext null
    }
    uri to resolveMimeType(context, uri, file)
  } ?: return false
  val (uri, mimeType) = prepared
  val intent = buildOpenFileIntent(
    uri = uri,
    mimeType = mimeType,
    isActivityContext = context.findActivity() != null,
  )
  return try {
    context.startActivity(intent)
    logcat(LOG_TAG, LogPriority.INFO) { "Opened file natively: name=${file.name}, mimeType=$mimeType" }
    true
  } catch (e: ActivityNotFoundException) {
    logcat(LOG_TAG, LogPriority.WARN) { "No app found to open ${file.name} ($mimeType): ${e.asLog()}" }
    false
  }
}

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

fun openAddToCalendar(context: Context, title: String, dueDateIso: String): Boolean {
  val beginMillis = try {
    LocalDate.parse(dueDateIso)
      .atStartOfDay(ZoneId.systemDefault())
      .toInstant()
      .toEpochMilli()
  } catch (e: DateTimeParseException) {
    logcat(LOG_TAG, LogPriority.WARN) { "Invalid calendar deadline date '$dueDateIso': ${e.asLog()}" }
    return false
  }
  val intent = Intent(Intent.ACTION_INSERT).apply {
    data = CalendarContract.Events.CONTENT_URI
    putExtra(CalendarContract.Events.TITLE, title)
    putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
  }
  return try {
    context.startActivity(intent)
    logcat(LOG_TAG, LogPriority.INFO) { "Launched calendar insert for dueDate=$dueDateIso" }
    true
  } catch (e: ActivityNotFoundException) {
    logcat(LOG_TAG, LogPriority.WARN) { "No calendar app found for dueDate=$dueDateIso: ${e.asLog()}" }
    false
  }
}

internal fun buildOpenFileIntent(
  uri: Uri,
  mimeType: String,
  isActivityContext: Boolean,
): Intent = Intent(Intent.ACTION_VIEW).apply {
  setDataAndType(uri, mimeType)
  addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  if (!isActivityContext) {
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

internal fun resolveMimeType(
  context: Context,
  uri: Uri,
  file: File,
): String {
  val providerType = context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() }
  if (providerType != null && !providerType.equals(GENERIC_BINARY_MIME, ignoreCase = true)) {
    return providerType
  }
  val ext = file.extension.lowercase(Locale.US)
  return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: providerType ?: "*/*"
}
