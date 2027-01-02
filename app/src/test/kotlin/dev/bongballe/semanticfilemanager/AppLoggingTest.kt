package dev.bongballe.semanticfilemanager

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.ActivityLifecycleEvent
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.base.AppLifecycleMonitor
import dev.bongballe.libs.base.AppLifecycleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val monitor = FakeAppLifecycleMonitor()
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(isDebug = true),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.any { it is AndroidLogcatLogger }).isTrue()
    assertThat(monitor.stateSubscriptionCount).isEqualTo(1)
    assertThat(monitor.eventSubscriptionCount).isEqualTo(1)
  }

  @Test
  fun install_whenInternalWithDebugTools_installsAndroidLogcatLoggerAndSubscribesToLifecycle() {
    val monitor = FakeAppLifecycleMonitor()
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(
        isDebug = false,
        isDebugToolsEnabled = true,
        buildType = "internal",
      ),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.any { it is AndroidLogcatLogger }).isTrue()
    assertThat(monitor.stateSubscriptionCount).isEqualTo(1)
    assertThat(monitor.eventSubscriptionCount).isEqualTo(1)
  }

  @Test
  fun install_whenRelease_doesNotInstallLoggerOrSubscribeToLifecycle() {
    val monitor = FakeAppLifecycleMonitor()
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(isDebug = false),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isFalse()
    assertThat(LogcatLogger.loggers).isEmpty()
    assertThat(monitor.stateSubscriptionCount).isEqualTo(0)
    assertThat(monitor.eventSubscriptionCount).isEqualTo(0)
  }

  @Test
  fun install_calledTwice_doesNotDuplicateLoggerOrLifecycleSubscriptions() {
    val monitor = FakeAppLifecycleMonitor()
    val initializer = LogcatInitializer(
      appConfig = FakeAppConfig(isDebug = true),
      appLifecycleMonitor = monitor,
      appScope = testScope,
    )

    initializer.install()
    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.count { it is AndroidLogcatLogger }).isEqualTo(1)
    assertThat(monitor.stateSubscriptionCount).isEqualTo(1)
    assertThat(monitor.eventSubscriptionCount).isEqualTo(1)
  }

  private class FakeAppLifecycleMonitor : AppLifecycleMonitor {
    private val _state = MutableStateFlow(AppLifecycleState.BACKGROUND)
    override val state: StateFlow<AppLifecycleState> = _state.asStateFlow()

    private val _activityEvents = MutableSharedFlow<ActivityLifecycleEvent>(extraBufferCapacity = 64)
    override val activityEvents: Flow<ActivityLifecycleEvent> = _activityEvents.asSharedFlow()

    val stateSubscriptionCount: Int get() = _state.subscriptionCount.value
    val eventSubscriptionCount: Int get() = _activityEvents.subscriptionCount.value
  }

  private data class FakeAppConfig(
    override val isDebug: Boolean,
    override val isDebugToolsEnabled: Boolean = isDebug,
    override val applicationId: String = "dev.bongballe.semanticfilemanager.test",
    override val buildType: String = if (isDebug) "debug" else "release",
    override val versionName: String = "1.0",
    override val versionCode: Int = 1,
  ) : AppConfig
}
