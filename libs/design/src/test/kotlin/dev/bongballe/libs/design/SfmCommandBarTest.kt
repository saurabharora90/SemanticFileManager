package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h240dp-xhdpi")
class SfmCommandBarTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun commandBar_collapsed_dispatchesClick() {
    var clicks = 0

    composeTestRule.setContentWithTheme {
      SfmCommandBar(
        onClick = { clicks++ },
        expanded = false,
        collapsedContent = {
          SfmCommandBarDefaults.SearchSparkleIcon(contentDescription = "Search / Ask")
        },
      ) {
        SfmCommandBarDefaults.Placeholder("Find files")
      }
    }

    composeTestRule.onNodeWithText("Find files").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("Search / Ask").assertIsDisplayed().performClick()
    assertThat(clicks).isEqualTo(1)
  }

  @Test
  fun commandBar_collapsedWithoutCollapsedContent_staysExpanded() {
    var clicks = 0

    composeTestRule.setContentWithTheme {
      SfmCommandBar(
        onClick = { clicks++ },
        expanded = false,
        collapsedContent = null,
      ) {
        SfmCommandBarDefaults.Placeholder("Find files")
      }
    }

    composeTestRule.onNodeWithText("Find files").assertIsDisplayed().performClick()
    assertThat(clicks).isEqualTo(1)
  }

  @Test
  fun command_bar_with_icons() {
    composeTestRule.setContentWithTheme {
      SfmCommandBar(
        onClick = {},
        modifier = Modifier.padding(16.dp),
        leadingContent = { SfmCommandBarDefaults.SearchIcon() },
        trailingContent = { SfmCommandBarDefaults.SparkleIcon() },
      ) {
        SfmCommandBarDefaults.Placeholder("Search or ask your files...")
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun command_bar_spotlight() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      SfmCommandBar(
        onClick = {},
        modifier = Modifier.padding(16.dp),
        containerColor = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        border = BorderStroke(1.5.dp, colors.primary),
        leadingContent = { SfmCommandBarDefaults.SearchIcon() },
        trailingContent = { SfmCommandBarDefaults.SparkleIcon() },
      ) {
        SfmCommandBarDefaults.Placeholder("Search / Ask")
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun command_bar_collapsed_search_sparkle() {
    composeTestRule.setContentWithTheme {
      Box(modifier = Modifier.padding(16.dp)) {
        SfmCommandBar(
          onClick = {},
          expanded = false,
          shadowElevation = 3.dp,
          collapsedContent = {
            SfmCommandBarDefaults.SearchSparkleIcon(contentDescription = "Search / Ask")
          },
        ) {
          SfmCommandBarDefaults.Placeholder("Search / Ask")
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun command_bar_collapsed_spotlight() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      Box(modifier = Modifier.padding(16.dp)) {
        SfmCommandBar(
          onClick = {},
          expanded = false,
          shadowElevation = 3.dp,
          containerColor = colors.primaryContainer,
          contentColor = colors.onPrimaryContainer,
          border = BorderStroke(1.5.dp, colors.primary),
          collapsedContent = {
            SfmCommandBarDefaults.SearchSparkleIcon(contentDescription = "Search / Ask")
          },
        ) {
          SfmCommandBarDefaults.Placeholder("Search / Ask")
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
