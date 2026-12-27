package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
@Config(qualifiers = "w412dp-h300dp-xhdpi")
class SfmButtonsTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun buttons_dispatchClicksAndRespectEnabled() {
    var primaryClicks = 0
    var tonalClicks = 0
    var outlinedClicks = 0
    var disabledClicks = 0

    composeTestRule.setContentWithTheme {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SfmPrimaryButton(onClick = { primaryClicks++ }) { Text("Primary") }
        SfmTonalButton(onClick = { tonalClicks++ }) { Text("Tonal") }
        SfmOutlinedButton(onClick = { outlinedClicks++ }) { Text("Outlined") }
        SfmPrimaryButton(onClick = { disabledClicks++ }, enabled = false) { Text("Disabled") }
      }
    }

    composeTestRule.onNodeWithText("Primary").performClick()
    composeTestRule.onNodeWithText("Tonal").performClick()
    composeTestRule.onNodeWithText("Outlined").performClick()
    composeTestRule.onNodeWithText("Disabled").performClick()

    assertThat(primaryClicks).isEqualTo(1)
    assertThat(tonalClicks).isEqualTo(1)
    assertThat(outlinedClicks).isEqualTo(1)
    assertThat(disabledClicks).isEqualTo(0)
  }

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
