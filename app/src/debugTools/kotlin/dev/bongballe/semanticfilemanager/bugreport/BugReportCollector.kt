package dev.bongballe.semanticfilemanager.bugreport

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.model.IndexProgress
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal data class BugReportMetadata(
  val timestampIso: String,
  val applicationId: String,
  val versionName: String,
  val versionCode: Int,
  val buildType: String,
  val manufacturer: String,
  val model: String,
  val androidRelease: String,
  val sdkInt: Int,
  val abis: String,
  val ramMb: Long,
  val hasAllFilesAccess: Boolean,
  val indexProgressSummary: String,
)

internal sealed interface SystemLogcatResult {
  data class Captured(val lines: List<String>, val truncated: Boolean = false) : SystemLogcatResult
  data class Unavailable(val reason: String) : SystemLogcatResult
}

internal data class BugReportDraft(
  val reportId: String,
  val screenshotFileName: String,
  val logFileName: String,
  val screenshot: CapturedScreenshot?,
  val metadata: BugReportMetadata,
  val appLogLines: List<String>,
  val systemLogcat: SystemLogcatResult,
  val logPreviewLines: List<String>,
  val baseLogBytes: Long? = null,
  val screenshotPreview: ImageBitmap? = null,
  val performanceSummary: String? = null,
) {
  val totalLogLineCount: Int
    get() = appLogLines.size + ((systemLogcat as? SystemLogcatResult.Captured)?.lines?.size ?: 0)
}

internal object BugReportCollector {
  private const val LOG_TAG = "BugReportCollector"
  private const val MAX_SYSTEM_LOG_LINES = 2_000
  private const val MAX_SYSTEM_LOG_BYTES = 1_500_000
  private const val LOGCAT_TIMEOUT_MS = 5_000L
  private const val PREVIEW_TAIL_LINES = 6
  private const val SCREENSHOT_PREVIEW_TARGET_WIDTH_PX = 480

  private val FILE_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
  private val ISO_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC)

  suspend fun collectDraft(
    context: Context,
    appConfig: AppConfig,
    inMemoryLogger: InMemoryLogcatLogger,
    indexProgress: IndexProgress,
    screenshot: CapturedScreenshot?,
    ioContext: CoroutineContext,
    nowInstant: Instant = Instant.now(),
    allFilesAccessChecker: () -> Boolean = { Environment.isExternalStorageManager() },
    performanceSummary: String? = null,
  ): BugReportDraft = withContext(ioContext) {
    val reportId = FILE_TIMESTAMP_FORMATTER.format(nowInstant)
    val metadata = collectMetadata(context, appConfig, indexProgress, nowInstant, allFilesAccessChecker)
    val appLogs = inMemoryLogger.snapshotFormatted()
    val systemLogcat = collectSystemLogcat(ioContext)
    val previewSource =
      when {
        appLogs.isNotEmpty() -> appLogs
        systemLogcat is SystemLogcatResult.Captured -> systemLogcat.lines
        else -> emptyList()
      }
    val baseLogBytes = formatBugReportLog(
      metadata = metadata,
      note = "",
      appLogs = appLogs,
      systemLogcat = systemLogcat,
      performanceSummary = performanceSummary,
    ).toByteArray(Charsets.UTF_8).size.toLong()
    val screenshotPreview = screenshot?.pngBytes?.let(::decodeDownsampledPreview)
    BugReportDraft(
      reportId = reportId,
      screenshotFileName = "sfm-bug-$reportId-screenshot.png",
      logFileName = "sfm-bug-$reportId-logcat.txt",
      screenshot = screenshot,
      metadata = metadata,
      appLogLines = appLogs,
      systemLogcat = systemLogcat,
      logPreviewLines = previewSource.takeLast(PREVIEW_TAIL_LINES),
      baseLogBytes = baseLogBytes,
      screenshotPreview = screenshotPreview,
      performanceSummary = performanceSummary,
    )
  }

  private fun decodeDownsampledPreview(bytes: ByteArray): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (bounds.outWidth / (sampleSize * 2) >= SCREENSHOT_PREVIEW_TARGET_WIDTH_PX) {
      sampleSize *= 2
    }
    val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)?.asImageBitmap()
  }

  suspend fun collectSystemLogcat(ioContext: CoroutineContext): SystemLogcatResult =
    withContext(ioContext) {
      val result = withTimeoutOrNull(LOGCAT_TIMEOUT_MS) {
        readSystemLogcatProcess()
      }
      result ?: SystemLogcatResult.Unavailable("System logcat timed out after ${LOGCAT_TIMEOUT_MS}ms.")
    }

  private fun readSystemLogcatProcess(): SystemLogcatResult {
    var process: Process? = null
    return try {
      process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", MAX_SYSTEM_LOG_LINES.toString())
        .redirectErrorStream(true)
        .start()
      val lines = mutableListOf<String>()
      var bytesRead = 0
      var truncated = false
      process.inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
        for (line in seq) {
          val lineBytes = line.toByteArray(Charsets.UTF_8).size + 1
          if (bytesRead + lineBytes > MAX_SYSTEM_LOG_BYTES || lines.size >= MAX_SYSTEM_LOG_LINES) {
            truncated = true
            break
          }
          lines.add(line)
          bytesRead += lineBytes
        }
      }
      SystemLogcatResult.Captured(lines = lines, truncated = truncated)
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: IOException) {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "System logcat capture failed: ${e.asLog()}" }
      SystemLogcatResult.Unavailable("System logcat unavailable: ${e.message ?: e::class.simpleName}")
    } catch (e: SecurityException) {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "System logcat permission denied: ${e.asLog()}" }
      SystemLogcatResult.Unavailable("System logcat permission denied: ${e.message ?: e::class.simpleName}")
    } finally {
      process?.destroy()
    }
  }

  fun formatBugReportLog(
    metadata: BugReportMetadata,
    note: String,
    appLogs: List<String>,
    systemLogcat: SystemLogcatResult,
    performanceSummary: String? = null,
  ): String = buildString {
    appendLine("=== Semantic File Manager Debug Bug Report ===")
    appendLine("Timestamp: ${metadata.timestampIso}")
    val trimmedNote = note.trim()
    if (trimmedNote.isNotEmpty()) {
      appendLine()
      appendLine("User Notes:")
      appendLine(trimmedNote)
    }
    appendLine()
    appendLine(
      "App: ${metadata.applicationId} v${metadata.versionName} (${metadata.versionCode}) " +
        "buildType=${metadata.buildType}",
    )
    appendLine(
      "Device: ${metadata.manufacturer} ${metadata.model}, Android ${metadata.androidRelease} " +
        "(SDK ${metadata.sdkInt}), ABIs=${metadata.abis}, RAM=${metadata.ramMb} MB",
    )
    appendLine(
      "Runtime: allFilesAccess=${metadata.hasAllFilesAccess}, indexProgress=${metadata.indexProgressSummary}",
    )
    if (!performanceSummary.isNullOrBlank()) {
      appendLine()
      appendLine("=== Frame Performance Summary ===")
      appendLine(performanceSummary.trimEnd())
    }
    appendLine()
    appendLine("=== In-App Log Buffer (${appLogs.size} entries) ===")
    if (appLogs.isEmpty()) {
      appendLine("(empty)")
    } else {
      appLogs.forEach { appendLine(it) }
    }
    appendLine()
    when (systemLogcat) {
      is SystemLogcatResult.Captured -> {
        val suffix = if (systemLogcat.truncated) ", truncated" else ""
        appendLine("=== System Logcat (${systemLogcat.lines.size} lines$suffix) ===")
        if (systemLogcat.lines.isEmpty()) {
          appendLine("(empty)")
        } else {
          systemLogcat.lines.forEach { appendLine(it) }
        }
      }
      is SystemLogcatResult.Unavailable -> {
        appendLine("=== System Logcat (unavailable) ===")
        appendLine(systemLogcat.reason)
      }
    }
  }

  private fun collectMetadata(
    context: Context,
    appConfig: AppConfig,
    indexProgress: IndexProgress,
    nowInstant: Instant,
    allFilesAccessChecker: () -> Boolean,
  ): BugReportMetadata {
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val memInfo = ActivityManager.MemoryInfo()
    activityManager?.getMemoryInfo(memInfo)
    val ramMb = memInfo.totalMem / (1024L * 1024L)

    return BugReportMetadata(
      timestampIso = ISO_TIMESTAMP_FORMATTER.format(nowInstant),
      applicationId = appConfig.applicationId,
      versionName = appConfig.versionName,
      versionCode = appConfig.versionCode,
      buildType = appConfig.buildType,
      manufacturer = Build.MANUFACTURER.orEmpty(),
      model = Build.MODEL.orEmpty(),
      androidRelease = Build.VERSION.RELEASE.orEmpty(),
      sdkInt = Build.VERSION.SDK_INT,
      abis = Build.SUPPORTED_ABIS.joinToString(","),
      ramMb = ramMb,
      hasAllFilesAccess = allFilesAccessChecker(),
      indexProgressSummary = indexProgress.toDebugSummary(),
    )
  }

  private fun IndexProgress.toDebugSummary(): String = when (this) {
    is IndexProgress.Idle -> "Idle"
    is IndexProgress.Scanning -> "Scanning(discovered=$discoveredCount)"
    is IndexProgress.Indexing -> "Indexing($processedCount/$totalCount)"
    is IndexProgress.Completed -> "Completed(indexed=$indexedCount, skipped=$skippedCount, removed=$removedCount)"
    is IndexProgress.Failed -> "Failed($message)"
  }
}
