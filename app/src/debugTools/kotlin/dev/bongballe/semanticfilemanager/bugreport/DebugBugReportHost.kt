package dev.bongballe.semanticfilemanager.bugreport

import android.content.ActivityNotFoundException
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.model.IndexProgress
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.LogcatLogger
import logcat.asLog
import logcat.logcat

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DebugBugReportHost
internal constructor(
  private val context: Context,
  private val appConfig: AppConfig,
  private val ioContext: CoroutineContext,
  private val appScope: CoroutineScope,
  private val exporter: BugReportExporter,
) : BugReportHost {

  @Inject
  constructor(
    context: Context,
    appConfig: AppConfig,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    context = context,
    appConfig = appConfig,
    ioContext = ioContext,
    appScope = appScope,
    exporter = BugReportExporter(context = context, ioContext = ioContext),
  )

  private val inMemoryLogger = InMemoryLogcatLogger()
  private val frameMetricsTracker = FrameMetricsTracker()
  private val loggerRegistered = AtomicBoolean(false)

  override fun installOnAppStartup() {
    if (!appConfig.isDebugToolsEnabled) return
    if (loggerRegistered.compareAndSet(false, true)) {
      if (!LogcatLogger.isInstalled) {
        LogcatLogger.install()
      }
      LogcatLogger.loggers += inMemoryLogger
      logcat(LogPriority.INFO, tag = LOG_TAG) { "Installed InMemoryLogcatLogger for debug shake-to-report" }
    }
  }

  internal fun saveDraftToDownloads(
    draft: BugReportDraft,
    note: String,
    includeScreenshot: Boolean,
    includeLogs: Boolean,
  ): Deferred<ExportResult> = appScope.async {
    try {
      exporter.saveToDownloads(
        draft = draft,
        note = note,
        includeScreenshot = includeScreenshot,
        includeLogs = includeLogs,
      )
    } catch (e: IOException) {
      logcat(LogPriority.ERROR, tag = LOG_TAG) { "Failed to save bug report to Downloads: ${e.asLog()}" }
      throw e
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Overlay(
    activity: ComponentActivity,
    indexProgressProvider: () -> IndexProgress,
    modifier: Modifier,
    currentRouteProvider: () -> String?,
  ) {
    val latestProgressProvider by rememberUpdatedState(indexProgressProvider)
    val routeProviderRef = remember { AtomicReference(currentRouteProvider) }
    SideEffect {
      routeProviderRef.set(currentRouteProvider)
    }
    var sheetState by remember { mutableStateOf<BugReportUiState?>(null) }
    var isCapturingWindow by remember { mutableStateOf(false) }
    val latestSheetState by rememberUpdatedState(sheetState)
    val latestCapturing by rememberUpdatedState(isCapturingWindow)
    val scope = rememberCoroutineScope()

    DisposableEffect(activity) {
      val frameMetricsThread = HandlerThread("sfm-frame-metrics").apply { start() }
      val frameMetricsHandler = Handler(frameMetricsThread.looper)
      var frameMetricsAttached = false
      val frameMetricsListener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, droppedFrames ->
        frameMetricsTracker.recordFrameMetrics(
          frameMetrics = frameMetrics,
          droppedFrames = droppedFrames,
          route = routeProviderRef.get().invoke(),
        )
      }
      val shakeListener = ShakeSensorListener(
        context = activity,
        onShake = {
          if (latestSheetState != null || latestCapturing) return@ShakeSensorListener
          isCapturingWindow = true
          scope.launch {
            try {
              // Capture the window BEFORE opening the sheet so the screenshot reflects the bug state.
              val screenshot = WindowScreenshotCapturer.captureWindowPng(activity, ioContext)
              sheetState = BugReportUiState.Capturing
              val draft = BugReportCollector.collectDraft(
                context = context,
                appConfig = appConfig,
                inMemoryLogger = inMemoryLogger,
                indexProgress = latestProgressProvider(),
                screenshot = screenshot,
                ioContext = ioContext,
                performanceSummary = frameMetricsTracker.formatSummary(),
              )
              if (sheetState != null) {
                sheetState = BugReportUiState.Ready(draft = draft)
              }
            } finally {
              isCapturingWindow = false
            }
          }
        },
      )
      fun startMonitoring() {
        shakeListener.start()
        if (!frameMetricsAttached) {
          activity.window.addOnFrameMetricsAvailableListener(frameMetricsListener, frameMetricsHandler)
          frameMetricsAttached = true
        }
      }
      fun stopMonitoring() {
        shakeListener.stop()
        if (frameMetricsAttached) {
          activity.window.removeOnFrameMetricsAvailableListener(frameMetricsListener)
          frameMetricsAttached = false
        }
      }
      val observer = LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_RESUME -> startMonitoring()
          Lifecycle.Event.ON_PAUSE -> stopMonitoring()
          else -> Unit
        }
      }
      activity.lifecycle.addObserver(observer)
      if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
        startMonitoring()
      }
      onDispose {
        activity.lifecycle.removeObserver(observer)
        stopMonitoring()
        frameMetricsThread.quitSafely()
      }
    }

    val current = sheetState ?: return
    SfmModalBottomSheet(
      onDismissRequest = { sheetState = null },
      modifier = modifier,
    ) {
      BugReportSheetContent(
        state = current,
        onNoteChange = { updatedNote ->
          val ready = sheetState as? BugReportUiState.Ready ?: return@BugReportSheetContent
          sheetState = ready.copy(note = updatedNote, savedResult = null, errorMessage = null)
        },
        onToggleScreenshot = { enabled ->
          val ready = sheetState as? BugReportUiState.Ready ?: return@BugReportSheetContent
          sheetState = ready.copy(includeScreenshot = enabled, savedResult = null, errorMessage = null)
        },
        onToggleLogs = { enabled ->
          val ready = sheetState as? BugReportUiState.Ready ?: return@BugReportSheetContent
          sheetState = ready.copy(includeLogs = enabled, savedResult = null, errorMessage = null)
        },
        onSaveToDownloads = {
          val ready = sheetState as? BugReportUiState.Ready ?: return@BugReportSheetContent
          if (ready.isSaving) return@BugReportSheetContent
          sheetState = ready.copy(isSaving = true, errorMessage = null)
          val saveJob = saveDraftToDownloads(
            draft = ready.draft,
            note = ready.note,
            includeScreenshot = ready.includeScreenshot,
            includeLogs = ready.includeLogs,
          )
          scope.launch {
            val nextState = try {
              val result = saveJob.await()
              ready.copy(isSaving = false, savedResult = result, errorMessage = null)
            } catch (e: IOException) {
              ready.copy(
                isSaving = false,
                errorMessage = "Failed to save report: ${e.message ?: "I/O error"}",
              )
            }
            if (sheetState != null) {
              sheetState = nextState
            }
          }
        },
        onShareFiles = {
          val ready = sheetState as? BugReportUiState.Ready ?: return@BugReportSheetContent
          sheetState = ready.copy(isSaving = true, errorMessage = null)
          scope.launch {
            val nextState = try {
              val files = exporter.prepareShareFiles(
                draft = ready.draft,
                note = ready.note,
                includeScreenshot = ready.includeScreenshot,
                includeLogs = ready.includeLogs,
              )
              val shareIntent = exporter.createShareIntent(files = files, note = ready.note)
              activity.startActivity(shareIntent)
              ready.copy(isSaving = false, errorMessage = null)
            } catch (e: IOException) {
              logcat(LogPriority.ERROR, tag = LOG_TAG) { "Failed to prepare bug report for sharing: ${e.asLog()}" }
              ready.copy(isSaving = false, errorMessage = "Failed to prepare files: ${e.message ?: "I/O error"}")
            } catch (e: ActivityNotFoundException) {
              logcat(LogPriority.WARN, tag = LOG_TAG) { "No app available to share bug report: ${e.asLog()}" }
              ready.copy(isSaving = false, errorMessage = "No share target available on this device.")
            }
            if (sheetState != null) {
              sheetState = nextState
            }
          }
        },
        onDismiss = { sheetState = null },
      )
    }
  }

  private companion object {
    const val LOG_TAG = "DebugBugReportHost"
  }
}
