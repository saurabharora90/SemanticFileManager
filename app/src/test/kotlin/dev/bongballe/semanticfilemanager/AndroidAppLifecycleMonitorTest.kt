package dev.bongballe.semanticfilemanager

import android.app.Activity
import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.ActivityLifecycleEvent
import dev.bongballe.libs.base.ActivityLifecycleEventType
import dev.bongballe.libs.base.AppLifecycleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AndroidAppLifecycleMonitorTest {

  private lateinit var monitor: AndroidAppLifecycleMonitor
  private lateinit var scope: CoroutineScope
  private val recordedStates = mutableListOf<AppLifecycleState>()
  private val recordedEvents = mutableListOf<ActivityLifecycleEvent>()

  @Before
  fun setUp() {
    val application = RuntimeEnvironment.getApplication()
    monitor = AndroidAppLifecycleMonitor(application)
    monitor.install()
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    recordedStates.clear()
    recordedEvents.clear()
    scope.launch { monitor.state.collect { recordedStates += it } }
    scope.launch { monitor.activityEvents.collect { recordedEvents += it } }
  }

  @After
  fun tearDown() {
    scope.cancel()
  }

  @Test
  fun initialState_isBackground() {
    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.BACKGROUND)
    assertThat(recordedStates).containsExactly(AppLifecycleState.BACKGROUND)
  }

  @Test
  fun createStartResume_transitionsToForegroundAndEmitsUnconflatedEvents() {
    Robolectric.buildActivity(ConfigChangingActivity::class.java)
      .create()
      .start()
      .resume()

    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.FOREGROUND)
    assertThat(recordedStates)
      .containsExactly(AppLifecycleState.BACKGROUND, AppLifecycleState.FOREGROUND)
      .inOrder()
    assertThat(recordedEvents)
      .containsExactly(
        ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.CREATED),
        ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.STARTED),
        ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.RESUMED),
      )
      .inOrder()
  }

  @Test
  fun navigatingToSecondActivity_keepsStateForeground() {
    val first = Robolectric.buildActivity(ConfigChangingActivity::class.java)
      .create()
      .start()
      .resume()
    val second = Robolectric.buildActivity(SecondaryTestActivity::class.java)
      .create()
      .start()
      .resume()

    first.pause().stop()

    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.FOREGROUND)
    assertThat(recordedStates)
      .containsExactly(AppLifecycleState.BACKGROUND, AppLifecycleState.FOREGROUND)
      .inOrder()
    assertThat(second.get().isFinishing).isFalse()
  }

  @Test
  fun configurationChange_keepsStateForegroundAndMarksFlags() {
    val controller = Robolectric.buildActivity(ConfigChangingActivity::class.java)
      .create()
      .start()
      .resume()
    recordedStates.clear()
    recordedEvents.clear()

    controller.get().simulatingConfigChange = true
    controller.pause().stop().destroy()
    Robolectric.buildActivity(ConfigChangingActivity::class.java)
      .create()
      .start()
      .resume()

    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.FOREGROUND)
    assertThat(recordedStates).isEmpty()
    assertThat(recordedEvents)
      .containsExactly(
        ActivityLifecycleEvent(
          activityName = "ConfigChangingActivity",
          type = ActivityLifecycleEventType.PAUSED,
          isChangingConfigurations = false,
        ),
        ActivityLifecycleEvent(
          activityName = "ConfigChangingActivity",
          type = ActivityLifecycleEventType.STOPPED,
          isChangingConfigurations = true,
        ),
        ActivityLifecycleEvent(
          activityName = "ConfigChangingActivity",
          type = ActivityLifecycleEventType.DESTROYED,
          isChangingConfigurations = true,
        ),
        ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.CREATED),
        ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.STARTED),
        ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.RESUMED),
      )
      .inOrder()
  }

  @Test
  fun stoppingLastActivityNormally_transitionsBackToBackground() {
    val controller = Robolectric.buildActivity(ConfigChangingActivity::class.java)
      .create()
      .start()
      .resume()

    controller.pause().stop()

    assertThat(monitor.state.value).isEqualTo(AppLifecycleState.BACKGROUND)
    assertThat(recordedStates)
      .containsExactly(
        AppLifecycleState.BACKGROUND,
        AppLifecycleState.FOREGROUND,
        AppLifecycleState.BACKGROUND,
      )
      .inOrder()
  }

  @Test
  fun install_calledTwice_doesNotDuplicateEvents() {
    monitor.install()

    Robolectric.buildActivity(ConfigChangingActivity::class.java).create()

    assertThat(recordedEvents).containsExactly(
      ActivityLifecycleEvent("ConfigChangingActivity", ActivityLifecycleEventType.CREATED),
    )
  }

  class ConfigChangingActivity : Activity() {
    var simulatingConfigChange: Boolean = false
    override fun isChangingConfigurations(): Boolean = simulatingConfigChange
  }

  class SecondaryTestActivity : Activity()
}
