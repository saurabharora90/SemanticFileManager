package dev.bongballe.libs.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h560dp-xhdpi")
class TypographyScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun light_typography_tokens() {
    composeTestRule.setThemeTestContent {
      val colors = MaterialTheme.colorScheme
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("Typography (Base vs Emphasized)", style = typography.titleMediumEmphasized)
        Surface(
          shape = MaterialTheme.shapes.largeIncreased,
          color = colors.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text("Display Small", style = typography.displaySmall)
            Text("Display Small Emph", style = typography.displaySmallEmphasized)
            Text("Headline Medium", style = typography.headlineMedium)
            Text("Headline Medium Emph", style = typography.headlineMediumEmphasized)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              Text("Title Medium", style = typography.titleMedium)
              Text("Title Medium Emph", style = typography.titleMediumEmphasized)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              Text("Body Medium", style = typography.bodyMedium)
              Text("Body Medium Emph", style = typography.bodyMediumEmphasized)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              Text("Label Large", style = typography.labelLarge)
              Text("Label Large Emph", style = typography.labelLargeEmphasized)
            }
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
