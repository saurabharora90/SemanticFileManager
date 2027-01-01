package dev.bongballe.libs.design

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
@Config(qualifiers = "w412dp-h180dp-xhdpi")
class SfmSectionHeaderScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun section_header_with_trailing_badge() {
    composeTestRule.setContentWithTheme {
      SfmSectionHeader(
        title = { SfmSectionHeaderDefaults.Title("Badges & Rows") },
        modifier = Modifier.padding(16.dp),
        trailingContent = {
          SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
            Text(text = "42.8 GB free", style = MaterialTheme.typography.labelMediumEmphasized)
          }
        },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
