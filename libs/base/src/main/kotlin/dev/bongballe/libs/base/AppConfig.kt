package dev.bongballe.libs.base

interface AppConfig {
  val isDebug: Boolean
  val isDebugToolsEnabled: Boolean get() = isDebug
  val applicationId: String
  val buildType: String
  val versionName: String
  val versionCode: Int
}
