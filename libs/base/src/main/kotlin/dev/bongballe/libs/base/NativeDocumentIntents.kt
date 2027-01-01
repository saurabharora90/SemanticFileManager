package dev.bongballe.libs.base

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
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

private const val LOG_TAG = "NativeDocumentIntents"
private const val GENERIC_BINARY_MIME = "application/octet-stream"
private const val TRASH_DIRECTORY_NAME = ".semantic_file_manager_trash"

fun isInsideTrashDirectory(file: File): Boolean {
  val resolved = try {
    file.canonicalFile
  } catch (_: IOException) {
    file.absoluteFile
  }
  var current: File? = resolved
  while (current != null) {
    if (current.name == TRASH_DIRECTORY_NAME) {
      return true
    }
    current = current.parentFile
  }
  return false
}

suspend fun openFileNatively(
  context: Context,
  file: File,
  ioContext: CoroutineContext,
): Boolean {
  val prepared = withContext(ioContext) {
    if (isInsideTrashDirectory(file)) {
      logcat(LOG_TAG, LogPriority.WARN) { "Refused to open trashed file natively: name=${file.name}" }
      return@withContext null
    }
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

fun buildOpenFileIntent(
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

fun resolveMimeType(
  context: Context,
  uri: Uri,
  file: File,
): String {
  val providerType = context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() }
  if (providerType != null && !providerType.equals(GENERIC_BINARY_MIME, ignoreCase = true)) {
    return providerType
  }
  val ext = file.extension.lowercase(Locale.ROOT)
  return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: providerType ?: "*/*"
}

fun buildAddToCalendarIntent(
  title: String,
  dueDateIso: String,
  zoneId: ZoneId = ZoneId.systemDefault(),
  isActivityContext: Boolean = true,
  description: String? = null,
): Intent? {
  val beginMillis = try {
    LocalDate.parse(dueDateIso)
      .atStartOfDay(zoneId)
      .toInstant()
      .toEpochMilli()
  } catch (e: DateTimeParseException) {
    logcat(LOG_TAG, LogPriority.WARN) { "Invalid calendar deadline date '$dueDateIso': ${e.asLog()}" }
    return null
  }
  return Intent(Intent.ACTION_INSERT).apply {
    data = CalendarContract.Events.CONTENT_URI
    putExtra(CalendarContract.Events.TITLE, title)
    if (!description.isNullOrBlank()) {
      putExtra(CalendarContract.Events.DESCRIPTION, description)
    }
    putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
    if (!isActivityContext) {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }
}

fun openAddToCalendar(
  context: Context,
  title: String,
  dueDateIso: String,
  description: String? = null,
): Boolean {
  val intent = buildAddToCalendarIntent(
    title = title,
    dueDateIso = dueDateIso,
    isActivityContext = context.findActivity() != null,
    description = description,
  ) ?: return false
  return try {
    context.startActivity(intent)
    logcat(LOG_TAG, LogPriority.INFO) { "Launched calendar insert for dueDate=$dueDateIso" }
    true
  } catch (e: ActivityNotFoundException) {
    logcat(LOG_TAG, LogPriority.WARN) { "No calendar app found for dueDate=$dueDateIso: ${e.asLog()}" }
    false
  }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}
