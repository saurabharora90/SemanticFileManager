package dev.bongballe.libs.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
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
@Config(qualifiers = "w412dp-h480dp-xhdpi")
class ShapesScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun light_shapes_and_controls() {
    composeTestRule.setThemeTestContent {
      val shapes = MaterialTheme.shapes
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text("Shapes", style = typography.titleMediumEmphasized)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ShapeSample("S 8", shapes.small, Modifier.weight(1f))
          ShapeSample("M 12", shapes.medium, Modifier.weight(1f))
          ShapeSample("L 16", shapes.large, Modifier.weight(1f))
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ShapeSample("L+ 20", shapes.largeIncreased, Modifier.weight(1f))
          ShapeSample("XL 28", shapes.extraLarge, Modifier.weight(1f))
          ShapeSample("XXL 48", shapes.extraExtraLarge, Modifier.weight(1f))
        }
        Text("Material 3 Controls", style = typography.titleMediumEmphasized)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(onClick = {}) { Text("Primary") }
          FilledTonalButton(onClick = {}) { Text("Tonal") }
          OutlinedButton(onClick = {}) { Text("Outline") }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(selected = true, onClick = {}, label = { Text("Folders") })
          FilterChip(selected = false, onClick = {}, label = { Text("Collections") })
          Spacer(modifier = Modifier.weight(1f))
          Switch(checked = true, onCheckedChange = {})
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}

@Composable
private fun ShapeSample(
  label: String,
  shape: Shape,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(52.dp),
    shape = shape,
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
  ) {
    Column(
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(text = label, style = MaterialTheme.typography.labelSmallEmphasized)
    }
  }
}
