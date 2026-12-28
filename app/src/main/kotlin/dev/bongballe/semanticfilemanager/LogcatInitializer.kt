package dev.bongballe.semanticfilemanager

import dev.bongballe.libs.base.AppConfig
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import logcat.AndroidLogcatLogger
import logcat.LogPriority
import logcat.LogcatLogger

@SingleIn(AppScope::class)
@Inject
class LogcatInitializer(private val appConfig: AppConfig) {
  fun install() {
    if (!appConfig.isDebug) return
    if (!LogcatLogger.isInstalled) {
      LogcatLogger.install()
    }
    if (LogcatLogger.loggers.none { it is AndroidLogcatLogger }) {
      LogcatLogger.loggers += AndroidLogcatLogger(minPriority = LogPriority.VERBOSE)
    }
  }
}
