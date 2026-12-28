package dev.bongballe.libs.base

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class AppLifecycleState {
  FOREGROUND,
  BACKGROUND,
}

enum class ActivityLifecycleEventType {
  CREATED,
  STARTED,
  RESUMED,
  PAUSED,
  STOPPED,
  DESTROYED,
}

data class ActivityLifecycleEvent(
  val activityName: String,
  val type: ActivityLifecycleEventType,
  val isChangingConfigurations: Boolean = false,
)

/**
 * Process-wide lifecycle stream backed by Android's Activity lifecycle callbacks in `:app`.
 *
 * Keeps Activity references out of `:libs:base` so repositories and ViewModels can observe
 * foreground/background state and screen transitions without leaking Activities or depending on
 * Android framework types in JVM tests.
 */
interface AppLifecycleMonitor {
  /** Current foreground/background state. Starts as [AppLifecycleState.BACKGROUND]. */
  val state: StateFlow<AppLifecycleState>

  /** Unconflated stream of discrete Activity lifecycle transitions. */
  val activityEvents: Flow<ActivityLifecycleEvent>
}
