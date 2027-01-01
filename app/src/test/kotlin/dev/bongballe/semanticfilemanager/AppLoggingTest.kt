package dev.bongballe.semanticfilemanager

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.AppLifecycleState
import dev.bongballe.libs.testing.fakes.FakeAppConfig
import dev.bongballe.libs.testing.fakes.FakeAppLifecycleMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import logcat.AndroidLogcatLogger
import logcat.LogcatLogger
import org.junit.After
import org.junit.Before
import org.junit.Test

class AppLoggingTest {

  private lateinit var testScope: CoroutineScope

  @Before
  fun setUp() {
    LogcatLogger.uninstall()
    LogcatLogger.loggers.clear()
    testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  }

  @After
  fun tearDown() {
    testScope.cancel()
    LogcatLogger.uninstall()
    LogcatLogger.loggers.clear()
  }

  @Test
  fun install_whenDebug_installsAndroidLogcatLoggerAndSubscribesToLifecycle() {
    val monitor = FakeAppLifecycleMonitor(AppLifecycleState.BACKGROUND)
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(isDebug = true, applicationId = "dev.bongballe.semanticfilemanager.test"),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.any { it is AndroidLogcatLogger }).isTrue()
    assertThat(monitor.mutableState.subscriptionCount.value).isEqualTo(1)
    assertThat(monitor.events.subscriptionCount.value).isEqualTo(1)
  }

  @Test
  fun install_whenInternalWithDebugTools_installsAndroidLogcatLoggerAndSubscribesToLifecycle() {
    val monitor = FakeAppLifecycleMonitor(AppLifecycleState.BACKGROUND)
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(
        isDebug = false,
        isDebugToolsEnabled = true,
        applicationId = "dev.bongballe.semanticfilemanager.test",
        buildType = "internal",
      ),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.any { it is AndroidLogcatLogger }).isTrue()
    assertThat(monitor.mutableState.subscriptionCount.value).isEqualTo(1)
    assertThat(monitor.events.subscriptionCount.value).isEqualTo(1)
  }

  @Test
  fun install_whenRelease_doesNotInstallLoggerOrSubscribeToLifecycle() {
    val monitor = FakeAppLifecycleMonitor(AppLifecycleState.BACKGROUND)
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(
        isDebug = false,
        applicationId = "dev.bongballe.semanticfilemanager.test",
        buildType = "release",
      ),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isFalse()
    assertThat(LogcatLogger.loggers).isEmpty()
    assertThat(monitor.mutableState.subscriptionCount.value).isEqualTo(0)
    assertThat(monitor.events.subscriptionCount.value).isEqualTo(0)
  }

  @Test
  fun install_calledTwice_doesNotDuplicateLoggerOrLifecycleSubscriptions() {
    val monitor = FakeAppLifecycleMonitor(AppLifecycleState.BACKGROUND)
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(isDebug = true, applicationId = "dev.bongballe.semanticfilemanager.test"),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()
    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.count { it is AndroidLogcatLogger }).isEqualTo(1)
    assertThat(monitor.mutableState.subscriptionCount.value).isEqualTo(1)
    assertThat(monitor.events.subscriptionCount.value).isEqualTo(1)
  }
}
