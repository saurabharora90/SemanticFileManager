package dev.bongballe.libs.design

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.assertIsDisplayed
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
@Config(qualifiers = "w412dp-h360dp-xhdpi")
class SfmEmptyStateCardTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun displaysContentAndDispatchesActionClick() {
    var clicks = 0

    composeTestRule.setContentWithTheme {
      SfmEmptyStateCard(
        icon = { SfmCommandBarDefaults.SparkleIcon() },
        title = { Text("Nothing here") },
        subtitle = { Text("Try adding a file.") },
        action = { SfmPrimaryButton(onClick = { clicks++ }) { Text("Scan") } },
      )
    }

    composeTestRule.onNodeWithText("Nothing here").assertIsDisplayed()
    composeTestRule.onNodeWithText("Try adding a file.").assertIsDisplayed()
    composeTestRule.onNodeWithText("Scan").performClick()
    assertThat(clicks).isEqualTo(1)
  }

  @Test
  fun empty_state_with_action() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      val typography = MaterialTheme.typography
      SfmEmptyStateCard(
        modifier = Modifier.padding(16.dp),
        icon = {
          Icon(
            painter = painterResource(id = R.drawable.ic_design_sparkle),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(32.dp),
          )
        },
        title = {
          Text(text = "No items yet", style = typography.titleMediumEmphasized)
        },
        subtitle = {
          Text(
            text = "Shared slot-based empty state card.",
            style = typography.bodyMedium,
            color = colors.onSurfaceVariant,
          )
        },
        action = {
          SfmTonalButton(onClick = {}) {
            Text(text = "Get started", style = typography.labelLargeEmphasized)
          }
        },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
