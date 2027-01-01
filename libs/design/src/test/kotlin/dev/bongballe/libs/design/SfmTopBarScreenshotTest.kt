package dev.bongballe.libs.design

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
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
class SfmTopBarScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun top_level_with_action_pill() {
    composeTestRule.setContentWithTheme {
      SfmTopBar(
        modifier = Modifier.padding(16.dp),
        title = { SfmTopBarDefaults.Title("Files") },
        actions = {
          SfmTopBarDefaults.ActionPill {
            SfmTopBarDefaults.ActionButton(
              iconRes = R.drawable.ic_design_search,
              contentDescription = "Search",
              onClick = {},
            )
            SfmTopBarDefaults.PillDivider()
            SfmTopBarDefaults.SettingsButton(onClick = {})
          }
        },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun detail_with_back_and_close() {
    composeTestRule.setContentWithTheme {
      SfmTopBar(
        modifier = Modifier.padding(16.dp),
        navigationIcon = { SfmTopBarDefaults.BackButton(onClick = {}) },
        title = { SfmTopBarDefaults.CompactTitle("Apartment") },
        actions = { SfmTopBarDefaults.CloseButton(onClick = {}) },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
