package dev.bongballe.semanticfilemanager

import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.base.AppLifecycleMonitor
import dev.bongballe.libs.base.qualifier.WithScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import logcat.AndroidLogcatLogger
import logcat.LogPriority
import logcat.LogcatLogger
import logcat.logcat

@SingleIn(AppScope::class)
@Inject
class LogcatInitializer(
  private val appConfig: AppConfig,
  private val appLifecycleMonitor: AppLifecycleMonitor,
  @WithScope(AppScope::class) private val appScope: CoroutineScope,
) {
  private val lifecycleLoggingStarted = AtomicBoolean(false)

  fun install() {
    if (!appConfig.isDebugToolsEnabled) return
    if (!LogcatLogger.isInstalled) {
      LogcatLogger.install()
    }
    if (LogcatLogger.loggers.none { it is AndroidLogcatLogger }) {
      LogcatLogger.loggers += AndroidLogcatLogger(minPriority = LogPriority.VERBOSE)
    }
    startLifecycleLogging()
  }

  fun logAppStarted() {
    logcat(LogPriority.INFO, tag = "SemanticFileManagerApp") {
      "SemanticFileManager started: version=${appConfig.versionName} (${appConfig.versionCode}), " +
        "buildType=${appConfig.buildType}"
    }
  }

  private fun startLifecycleLogging() {
    if (!lifecycleLoggingStarted.compareAndSet(false, true)) return
    appScope.launch(start = CoroutineStart.UNDISPATCHED) {
      appLifecycleMonitor.state.drop(1).collect { state ->
        logcat(LogPriority.INFO, tag = LIFECYCLE_LOG_TAG) { "App lifecycle state: $state" }
      }
    }
    appScope.launch(start = CoroutineStart.UNDISPATCHED) {
      appLifecycleMonitor.activityEvents.collect { event ->
        logcat(LogPriority.DEBUG, tag = LIFECYCLE_LOG_TAG) {
          if (event.isChangingConfigurations) {
            "Activity ${event.activityName}: ${event.type} (changingConfigurations=true)"
          } else {
            "Activity ${event.activityName}: ${event.type}"
          }
        }
      }
    }
  }

  private companion object {
    const val LIFECYCLE_LOG_TAG = "AppLifecycle"
  }
}
