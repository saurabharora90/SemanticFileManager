package dev.bongballe.libs.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SfmAnimationTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun rememberLazyAnimatedColor_staysStaticThenAnimatesBothWays() {
    var target by mutableStateOf(Color.Red)
    lateinit var animated: State<Color>

    composeTestRule.setContent {
      animated = rememberLazyAnimatedColor(
        targetValue = target,
        animationSpec = tween(durationMillis = 100),
      )
    }

    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(Color.Red)

    composeTestRule.runOnIdle { target = Color.Blue }
    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(Color.Blue)

    composeTestRule.runOnIdle { target = Color.Red }
    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(Color.Red)
  }

  @Test
  fun rememberLazyAnimatedColor_interpolatesAndReversesMidFlight() {
    var target by mutableStateOf(Color.Red)
    lateinit var animated: State<Color>

    composeTestRule.setContent {
      animated = rememberLazyAnimatedColor(
        targetValue = target,
        animationSpec = tween(durationMillis = 200, easing = LinearEasing),
      )
    }

    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(Color.Red)
    composeTestRule.mainClock.autoAdvance = false

    composeTestRule.runOnUiThread {
      target = Color.Blue
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeBy(80L)
    val midValue = animated.value
    assertThat(midValue).isNotEqualTo(Color.Red)
    assertThat(midValue).isNotEqualTo(Color.Blue)
    assertThat(midValue.red).isGreaterThan(0f)
    assertThat(midValue.red).isLessThan(1f)
    assertThat(midValue.blue).isGreaterThan(0f)
    assertThat(midValue.blue).isLessThan(1f)

    composeTestRule.runOnUiThread {
      target = Color.Red
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeByFrame()
    val reverseStart = animated.value
    assertThat(reverseStart).isNotEqualTo(Color.Red)

    composeTestRule.mainClock.advanceTimeBy(64L)
    val reversingValue = animated.value
    assertThat(reversingValue).isNotEqualTo(Color.Red)
    assertThat(reversingValue.red).isGreaterThan(reverseStart.red)
    assertThat(reversingValue.blue).isLessThan(reverseStart.blue)

    composeTestRule.mainClock.advanceTimeBy(300L)
    assertThat(animated.value).isEqualTo(Color.Red)
  }

  @Test
  fun rememberLazyAnimatedDp_staysStaticThenAnimatesBothWays() {
    var target by mutableStateOf(4.dp)
    lateinit var animated: State<Dp>

    composeTestRule.setContent {
      animated = rememberLazyAnimatedDp(
        targetValue = target,
        animationSpec = tween(durationMillis = 100),
      )
    }

    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(4.dp)

    composeTestRule.runOnIdle { target = 16.dp }
    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(16.dp)

    composeTestRule.runOnIdle { target = 4.dp }
    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(4.dp)
  }

  @Test
  fun rememberLazyAnimatedDp_interpolatesAndReversesMidFlight() {
    var target by mutableStateOf(4.dp)
    lateinit var animated: State<Dp>

    composeTestRule.setContent {
      animated = rememberLazyAnimatedDp(
        targetValue = target,
        animationSpec = tween(durationMillis = 200, easing = LinearEasing),
      )
    }

    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(4.dp)
    composeTestRule.mainClock.autoAdvance = false

    composeTestRule.runOnUiThread {
      target = 16.dp
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeBy(80L)
    val midValue = animated.value.value
    assertThat(midValue).isGreaterThan(4f)
    assertThat(midValue).isLessThan(16f)

    composeTestRule.runOnUiThread {
      target = 4.dp
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeByFrame()
    val reverseStart = animated.value.value
    assertThat(reverseStart).isGreaterThan(4f)

    composeTestRule.mainClock.advanceTimeBy(64L)
    val reversingValue = animated.value.value
    assertThat(reversingValue).isGreaterThan(4f)
    assertThat(reversingValue).isLessThan(reverseStart)

    composeTestRule.mainClock.advanceTimeBy(300L)
    assertThat(animated.value).isEqualTo(4.dp)
  }

  @Test
  fun rememberLazyAnimatedFloat_staysStaticThenAnimatesBothWays() {
    var target by mutableFloatStateOf(1f)
    lateinit var animated: State<Float>

    composeTestRule.setContent {
      animated = rememberLazyAnimatedFloat(
        targetValue = target,
        animationSpec = tween(durationMillis = 100),
      )
    }

    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(1f)

    composeTestRule.runOnIdle { target = 0.25f }
    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(0.25f)

    composeTestRule.runOnIdle { target = 1f }
    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(1f)
  }

  @Test
  fun rememberLazyAnimatedFloat_interpolatesAndReversesMidFlight() {
    var target by mutableFloatStateOf(1f)
    lateinit var animated: State<Float>

    composeTestRule.setContent {
      animated = rememberLazyAnimatedFloat(
        targetValue = target,
        animationSpec = tween(durationMillis = 200, easing = LinearEasing),
      )
    }

    composeTestRule.waitForIdle()
    assertThat(animated.value).isEqualTo(1f)
    composeTestRule.mainClock.autoAdvance = false

    composeTestRule.runOnUiThread {
      target = 0f
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeBy(80L)
    val midValue = animated.value
    assertThat(midValue).isGreaterThan(0f)
    assertThat(midValue).isLessThan(1f)

    composeTestRule.runOnUiThread {
      target = 1f
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.mainClock.advanceTimeByFrame()
    composeTestRule.mainClock.advanceTimeByFrame()
    val reverseStart = animated.value
    assertThat(reverseStart).isLessThan(1f)

    composeTestRule.mainClock.advanceTimeBy(64L)
    val reversingValue = animated.value
    assertThat(reversingValue).isLessThan(1f)
    assertThat(reversingValue).isGreaterThan(reverseStart)

    composeTestRule.mainClock.advanceTimeBy(300L)
    assertThat(animated.value).isEqualTo(1f)
  }
}
