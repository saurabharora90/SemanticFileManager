package dev.bongballe.semanticfilemanager

import dev.bongballe.libs.base.AppConfig
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class AppBuildConfig : AppConfig {
  override val isDebug: Boolean = BuildConfig.DEBUG
  override val isDebugToolsEnabled: Boolean = BuildConfig.DEBUG_TOOLS_ENABLED
  override val applicationId: String = BuildConfig.APPLICATION_ID
  override val buildType: String = BuildConfig.BUILD_TYPE
  override val versionName: String = BuildConfig.VERSION_NAME
  override val versionCode: Int = BuildConfig.VERSION_CODE
}
