package dev.bongballe.semanticfilemanager

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.AppConfig
import logcat.AndroidLogcatLogger
import logcat.LogcatLogger
import org.junit.After
import org.junit.Before
import org.junit.Test

class AppLoggingTest {

  @Before
  fun setUp() {
    LogcatLogger.uninstall()
    LogcatLogger.loggers.clear()
  }

  @After
  fun tearDown() {
    LogcatLogger.uninstall()
    LogcatLogger.loggers.clear()
  }

  @Test
  fun install_whenDebug_installsAndroidLogcatLogger() {
    val initializer = LogcatInitializer(FakeAppConfig(isDebug = true))

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.any { it is AndroidLogcatLogger }).isTrue()
  }

  @Test
  fun install_whenRelease_doesNotInstallLogger() {
    val initializer = LogcatInitializer(FakeAppConfig(isDebug = false))

    initializer.install()

    assertThat(LogcatLogger.isInstalled).isFalse()
    assertThat(LogcatLogger.loggers).isEmpty()
  }

  @Test
  fun install_calledTwice_doesNotDuplicateLogger() {
    val initializer = LogcatInitializer(FakeAppConfig(isDebug = true))

    initializer.install()
    initializer.install()

    assertThat(LogcatLogger.isInstalled).isTrue()
    assertThat(LogcatLogger.loggers.count { it is AndroidLogcatLogger }).isEqualTo(1)
  }

  @Test
  fun appBuildConfig_exposesBuildConfigValues() {
    val config = AppBuildConfig()

    assertThat(config.isDebug).isEqualTo(BuildConfig.DEBUG)
    assertThat(config.applicationId).isEqualTo(BuildConfig.APPLICATION_ID)
    assertThat(config.buildType).isEqualTo(BuildConfig.BUILD_TYPE)
    assertThat(config.versionName).isEqualTo(BuildConfig.VERSION_NAME)
    assertThat(config.versionCode).isEqualTo(BuildConfig.VERSION_CODE)
  }

  private data class FakeAppConfig(
    override val isDebug: Boolean,
    override val applicationId: String = "dev.bongballe.semanticfilemanager.test",
    override val buildType: String = if (isDebug) "debug" else "release",
    override val versionName: String = "1.0",
    override val versionCode: Int = 1,
  ) : AppConfig
}
