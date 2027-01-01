package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
@Config(qualifiers = "w412dp-h300dp-xhdpi")
class SfmButtonsScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun button_variants() {
    composeTestRule.setContentWithTheme {
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          SfmPrimaryButton(onClick = {}) {
            Text(text = "Primary", style = typography.labelLargeEmphasized)
          }
          SfmTonalButton(onClick = {}) {
            Text(text = "Tonal", style = typography.labelLargeEmphasized)
          }
          SfmOutlinedButton(onClick = {}) {
            Text(text = "Outlined", style = typography.labelLargeEmphasized)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          SfmPrimaryButton(onClick = {}, enabled = false) {
            Text(text = "Primary", style = typography.labelLargeEmphasized)
          }
          SfmTonalButton(onClick = {}, enabled = false) {
            Text(text = "Tonal", style = typography.labelLargeEmphasized)
          }
          SfmOutlinedButton(onClick = {}, enabled = false) {
            Text(text = "Outlined", style = typography.labelLargeEmphasized)
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
