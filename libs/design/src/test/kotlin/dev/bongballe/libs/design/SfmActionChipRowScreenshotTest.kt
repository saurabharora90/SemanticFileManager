package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Box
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
class SfmActionChipRowScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun action_chip_row_wraps_chips() {
    composeTestRule.setContentWithTheme {
      Box(modifier = Modifier.padding(16.dp)) {
        SfmActionChipRow {
          SfmActionChipRowDefaults.Chip(
            label = "Add to calendar",
            emphasized = true,
            leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_calendar_add) },
            onClick = {},
          )
          SfmActionChipRowDefaults.Chip(
            label = "Share clean",
            emphasized = true,
            leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_share_clean) },
            onClick = {},
          )
          SfmActionChipRowDefaults.Chip(
            label = "Compare versions",
            emphasized = true,
            leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_compare) },
            onClick = {},
          )
          SfmActionChipRowDefaults.Chip(
            label = "Open source",
            leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_open_in_new) },
            onClick = {},
          )
          SfmActionChipRowDefaults.Chip(
            label = "Comparing...",
            enabled = false,
            emphasized = true,
            leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_compare) },
            onClick = {},
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
