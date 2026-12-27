package dev.bongballe.libs.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
@Config(qualifiers = "w412dp-h640dp-xhdpi")
class ColorSchemeScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun light_color_roles() {
    composeTestRule.setThemeTestContent {
      val colors = MaterialTheme.colorScheme
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("Color Roles", style = typography.titleMediumEmphasized)
        ColorPairRow(
          firstLabel = "primary",
          firstBg = colors.primary,
          firstFg = colors.onPrimary,
          secondLabel = "primaryContainer",
          secondBg = colors.primaryContainer,
          secondFg = colors.onPrimaryContainer,
        )
        ColorPairRow(
          firstLabel = "secondary",
          firstBg = colors.secondary,
          firstFg = colors.onSecondary,
          secondLabel = "secondaryContainer",
          secondBg = colors.secondaryContainer,
          secondFg = colors.onSecondaryContainer,
        )
        ColorPairRow(
          firstLabel = "tertiary",
          firstBg = colors.tertiary,
          firstFg = colors.onTertiary,
          secondLabel = "tertiaryContainer",
          secondBg = colors.tertiaryContainer,
          secondFg = colors.onTertiaryContainer,
        )
        ColorPairRow(
          firstLabel = "error",
          firstBg = colors.error,
          firstFg = colors.onError,
          secondLabel = "errorContainer",
          secondBg = colors.errorContainer,
          secondFg = colors.onErrorContainer,
        )
        SwatchCard(
          label = "inverseSurface / inverseOnSurface",
          background = colors.inverseSurface,
          content = colors.inverseOnSurface,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text = "Surface Container Ladder",
          style = typography.labelLargeEmphasized,
          color = colors.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          LadderSwatch("Lowest", colors.surfaceContainerLowest, Modifier.weight(1f))
          LadderSwatch("Low", colors.surfaceContainerLow, Modifier.weight(1f))
          LadderSwatch("Base", colors.surfaceContainer, Modifier.weight(1f))
          LadderSwatch("High", colors.surfaceContainerHigh, Modifier.weight(1f))
          LadderSwatch("Highest", colors.surfaceContainerHighest, Modifier.weight(1f))
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}

@Composable
private fun ColorPairRow(
  firstLabel: String,
  firstBg: Color,
  firstFg: Color,
  secondLabel: String,
  secondBg: Color,
  secondFg: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    SwatchCard(firstLabel, firstBg, firstFg, Modifier.weight(1f))
    SwatchCard(secondLabel, secondBg, secondFg, Modifier.weight(1f))
  }
}

@Composable
private fun SwatchCard(
  label: String,
  background: Color,
  content: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(44.dp),
    shape = MaterialTheme.shapes.medium,
    color = background,
    contentColor = content,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.Center,
    ) {
      Text(text = label, style = MaterialTheme.typography.labelMediumEmphasized)
    }
  }
}

@Composable
private fun LadderSwatch(
  label: String,
  background: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(52.dp),
    shape = MaterialTheme.shapes.medium,
    color = background,
    contentColor = MaterialTheme.colorScheme.onSurface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(
      modifier = Modifier.padding(4.dp),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(text = label, style = MaterialTheme.typography.labelSmall)
    }
  }
}
