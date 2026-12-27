package dev.bongballe.libs.design

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class DesignComponentsTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun topBar_rendersDefaultsAndSupportsCustomSlots() {
    var backClicks = 0
    var settingsClicks = 0
    var customClicks = 0

    composeTestRule.setContentWithTheme {
      SfmTopBar(
        navigationIcon = { SfmTopBar.BackButton(onClick = { backClicks++ }) },
        title = { SfmTopBar.Title("Library") },
        actions = {
          SfmTopBar.ActionPill {
            SfmTopBar.ActionButton(
              iconRes = R.drawable.ic_design_search,
              contentDescription = "Custom search",
              onClick = { customClicks++ },
            )
            SfmTopBar.PillDivider()
            SfmTopBar.SettingsButton(onClick = { settingsClicks++ })
          }
        },
      )
    }

    composeTestRule.onNodeWithText("Library").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Back").performClick()
    composeTestRule.onNodeWithContentDescription("Custom search").performClick()
    composeTestRule.onNodeWithContentDescription("Settings").performClick()

    assertThat(backClicks).isEqualTo(1)
    assertThat(customClicks).isEqualTo(1)
    assertThat(settingsClicks).isEqualTo(1)
  }

  @Test
  fun filterChipAndCommandBar_dispatchClicksAndToggleState() {
    var commandClicks = 0

    composeTestRule.setContentWithTheme {
      var selected by remember { mutableStateOf(false) }
      androidx.compose.foundation.layout.Column {
        SfmFilterChip(selected = selected, onClick = { selected = !selected }) {
          SfmFilterChip.Label(text = if (selected) "Selected" else "Unselected", selected = selected)
        }
        SfmCommandBar(
          onClick = { commandClicks++ },
          leadingContent = { SfmCommandBar.SearchIcon() },
        ) {
          SfmCommandBar.Placeholder("Find files")
        }
      }
    }

    composeTestRule.onNodeWithText("Unselected").performClick()
    composeTestRule.onNodeWithText("Selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Find files").performClick()
    assertThat(commandClicks).isEqualTo(1)
  }

  @Test
  fun listItemCard_supportsClickAndLongClickAndEmptyStateRenders() {
    var clicks = 0
    var longClicks = 0

    composeTestRule.setContentWithTheme {
      androidx.compose.foundation.layout.Column {
        SfmListItemCard(
          headlineContent = { Text("Lease.pdf") },
          supportingContent = { Text("2.4 MB") },
          onClick = { clicks++ },
          onLongClick = { longClicks++ },
        )
        SfmEmptyStateCard(
          icon = { SfmCommandBar.SparkleIcon() },
          title = { Text("Nothing here") },
        )
      }
    }

    composeTestRule.onNodeWithText("Lease.pdf").performClick()
    composeTestRule.onNodeWithText("Lease.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("Nothing here").assertIsDisplayed()

    assertThat(clicks).isEqualTo(1)
    assertThat(longClicks).isEqualTo(1)
  }

  @Test
  fun modalBottomSheet_displaysExpandedContent() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        Text("Sheet action item")
      }
    }

    composeTestRule.onNodeWithText("Sheet action item").assertIsDisplayed()
  }
}
