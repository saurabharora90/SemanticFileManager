package dev.bongballe.libs.base

interface AppConfig {
  val isDebug: Boolean
  val applicationId: String
  val buildType: String
  val versionName: String
  val versionCode: Int
}
