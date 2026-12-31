package dev.bongballe.libs.design

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.setContentWithTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class SfmSnackbarHostTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun shortSnackbar_dismissesAfterShortDuration() {
    val hostState = SnackbarHostState()
    lateinit var scope: CoroutineScope
    var result: SnackbarResult? = null

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.setContentWithTheme {
        scope = rememberCoroutineScope()
        SfmSnackbarHost(hostState = hostState)
      }
      composeTestRule.mainClock.advanceTimeByFrame()

      scope.launch {
        result = hostState.showSnackbar(message = "Saved", duration = SnackbarDuration.Short)
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(1_900L)
      composeTestRule.onNodeWithText("Saved").assertIsDisplayed()
      assertThat(result).isNull()

      composeTestRule.mainClock.advanceTimeBy(700L)
      composeTestRule.waitForIdle()
      assertThat(result).isEqualTo(SnackbarResult.Dismissed)
      composeTestRule.onNodeWithText("Saved").assertDoesNotExist()
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
  }

  @Test
  fun longSnackbar_dismissesAfterLongDurationAndSupportsActionBeforeTimeout() {
    val hostState = SnackbarHostState()
    lateinit var scope: CoroutineScope
    var firstResult: SnackbarResult? = null
    var secondResult: SnackbarResult? = null

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.setContentWithTheme {
        scope = rememberCoroutineScope()
        SfmSnackbarHost(hostState = hostState)
      }
      composeTestRule.mainClock.advanceTimeByFrame()

      scope.launch {
        firstResult = hostState.showSnackbar(
          message = "Moved file to Trash",
          actionLabel = "Undo",
          duration = SnackbarDuration.Long,
        )
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(3_900L)
      composeTestRule.onNodeWithText("Moved file to Trash").assertIsDisplayed()
      assertThat(firstResult).isNull()

      composeTestRule.mainClock.advanceTimeBy(700L)
      composeTestRule.waitForIdle()
      assertThat(firstResult).isEqualTo(SnackbarResult.Dismissed)
      composeTestRule.onNodeWithText("Moved file to Trash").assertDoesNotExist()

      scope.launch {
        secondResult = hostState.showSnackbar(
          message = "Moved second file to Trash",
          actionLabel = "Undo",
          duration = SnackbarDuration.Long,
        )
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(1_000L)
      composeTestRule.onNodeWithText("Undo").performClick()
      composeTestRule.mainClock.advanceTimeBy(700L)
      composeTestRule.waitForIdle()
      assertThat(secondResult).isEqualTo(SnackbarResult.ActionPerformed)
      composeTestRule.onNodeWithText("Moved second file to Trash").assertDoesNotExist()
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
  }

  @Test
  fun indefiniteSnackbar_staysVisiblePastLongDuration() {
    val hostState = SnackbarHostState()
    lateinit var scope: CoroutineScope
    var result: SnackbarResult? = null

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.setContentWithTheme {
        scope = rememberCoroutineScope()
        SfmSnackbarHost(hostState = hostState)
      }
      composeTestRule.mainClock.advanceTimeByFrame()

      scope.launch {
        result = hostState.showSnackbar(
          message = "Indexing paused",
          duration = SnackbarDuration.Indefinite,
        )
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(15_000L)
      composeTestRule.onNodeWithText("Indexing paused").assertIsDisplayed()
      assertThat(result).isNull()
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
  }

  @Test
  fun accessibilityManager_extendsTimeoutWhenRecommended() {
    val hostState = SnackbarHostState()
    lateinit var scope: CoroutineScope
    var result: SnackbarResult? = null
    val fakeManager = object : AccessibilityManager {
      override fun calculateRecommendedTimeoutMillis(
        originalTimeoutMillis: Long,
        containsIcons: Boolean,
        containsText: Boolean,
        containsControls: Boolean,
      ): Long = maxOf(originalTimeoutMillis, 6_000L)
    }

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.setContentWithTheme {
        scope = rememberCoroutineScope()
        CompositionLocalProvider(LocalAccessibilityManager provides fakeManager) {
          SfmSnackbarHost(hostState = hostState)
        }
      }
      composeTestRule.mainClock.advanceTimeByFrame()

      scope.launch {
        result = hostState.showSnackbar(message = "Copied", duration = SnackbarDuration.Short)
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(5_900L)
      composeTestRule.onNodeWithText("Copied").assertIsDisplayed()
      assertThat(result).isNull()

      composeTestRule.mainClock.advanceTimeBy(700L)
      composeTestRule.waitForIdle()
      assertThat(result).isEqualTo(SnackbarResult.Dismissed)
      composeTestRule.onNodeWithText("Copied").assertDoesNotExist()
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
  }
}
