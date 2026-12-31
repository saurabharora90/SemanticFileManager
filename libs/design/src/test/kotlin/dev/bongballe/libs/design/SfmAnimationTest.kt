package dev.bongballe.libs.design

import androidx.compose.animation.core.tween
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
}
