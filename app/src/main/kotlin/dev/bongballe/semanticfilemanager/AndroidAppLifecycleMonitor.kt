package dev.bongballe.semanticfilemanager

import android.app.Activity
import android.app.Application
import android.os.Bundle
import dev.bongballe.libs.base.ActivityLifecycleEvent
import dev.bongballe.libs.base.ActivityLifecycleEventType
import dev.bongballe.libs.base.AppLifecycleMonitor
import dev.bongballe.libs.base.AppLifecycleState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class AndroidAppLifecycleMonitor(private val application: Application) : AppLifecycleMonitor {

  private val installed = AtomicBoolean(false)
  private var startedActivities = 0
  private var changingConfigurations = false

  private val _state = MutableStateFlow(AppLifecycleState.BACKGROUND)
  override val state: StateFlow<AppLifecycleState> = _state.asStateFlow()

  private val _activityEvents = MutableSharedFlow<ActivityLifecycleEvent>(
    extraBufferCapacity = EVENT_BUFFER_CAPACITY,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
  )
  override val activityEvents: Flow<ActivityLifecycleEvent> = _activityEvents.asSharedFlow()

  private val callbacks = object : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
      emitEvent(activity, ActivityLifecycleEventType.CREATED)
    }

    override fun onActivityStarted(activity: Activity) {
      if (!changingConfigurations && startedActivities == 0) {
        _state.value = AppLifecycleState.FOREGROUND
      }
      startedActivities += 1
      changingConfigurations = false
      emitEvent(activity, ActivityLifecycleEventType.STARTED)
    }

    override fun onActivityResumed(activity: Activity) {
      emitEvent(activity, ActivityLifecycleEventType.RESUMED)
    }

    override fun onActivityPaused(activity: Activity) {
      emitEvent(activity, ActivityLifecycleEventType.PAUSED)
    }

    override fun onActivityStopped(activity: Activity) {
      changingConfigurations = activity.isChangingConfigurations
      startedActivities = (startedActivities - 1).coerceAtLeast(0)
      if (!changingConfigurations && startedActivities == 0) {
        _state.value = AppLifecycleState.BACKGROUND
      }
      emitEvent(
        activity = activity,
        type = ActivityLifecycleEventType.STOPPED,
        isChangingConfigurations = changingConfigurations,
      )
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
      emitEvent(
        activity = activity,
        type = ActivityLifecycleEventType.DESTROYED,
        isChangingConfigurations = activity.isChangingConfigurations,
      )
    }
  }

  fun install() {
    if (installed.compareAndSet(false, true)) {
      application.registerActivityLifecycleCallbacks(callbacks)
    }
  }

  private fun emitEvent(
    activity: Activity,
    type: ActivityLifecycleEventType,
    isChangingConfigurations: Boolean = false,
  ) {
    val activityName = activity::class.java.simpleName.ifEmpty { activity::class.java.name }
    _activityEvents.tryEmit(
      ActivityLifecycleEvent(
        activityName = activityName,
        type = type,
        isChangingConfigurations = isChangingConfigurations,
      ),
    )
  }

  private companion object {
    const val EVENT_BUFFER_CAPACITY = 64
  }
}
