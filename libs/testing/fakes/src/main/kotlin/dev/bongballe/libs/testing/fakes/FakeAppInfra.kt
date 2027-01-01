package dev.bongballe.libs.testing.fakes

import dev.bongballe.libs.base.ActivityLifecycleEvent
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.base.AppLifecycleMonitor
import dev.bongballe.libs.base.AppLifecycleState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class FakeAppConfig(
  override val isDebug: Boolean = true,
  override val isDebugToolsEnabled: Boolean = isDebug,
  override val applicationId: String = "dev.bongballe.semanticfilemanager",
  override val buildType: String = "debug",
  override val versionName: String = "1.0.0",
  override val versionCode: Int = 1,
) : AppConfig

open class FakeAppLifecycleMonitor(initial: AppLifecycleState = AppLifecycleState.FOREGROUND) : AppLifecycleMonitor {
  val mutableState = MutableStateFlow(initial)
  override val state: StateFlow<AppLifecycleState> = mutableState
  val events = MutableSharedFlow<ActivityLifecycleEvent>(extraBufferCapacity = 16)
  override val activityEvents: Flow<ActivityLifecycleEvent> = events
}
