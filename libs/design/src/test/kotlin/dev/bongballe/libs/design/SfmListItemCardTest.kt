package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
class SfmListItemCardTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun supportsClickAndLongClick() {
    var clicks = 0
    var longClicks = 0

    composeTestRule.setContentWithTheme {
      SfmListItemCard(
        headlineContent = { Text("Lease.pdf") },
        supportingContent = { Text("2.4 MB") },
        onClick = { clicks++ },
        onLongClick = { longClicks++ },
      )
    }

    composeTestRule.onNodeWithText("Lease.pdf").performClick()
    composeTestRule.onNodeWithText("Lease.pdf").performTouchInput { longClick() }

    assertThat(clicks).isEqualTo(1)
    assertThat(longClicks).isEqualTo(1)
  }

  @Test
  fun default_and_selected_states() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        SfmListItemCard(
          headlineContent = {
            Text(text = "Lease_2027_Final.pdf", style = typography.titleSmallEmphasized)
          },
          supportingContent = {
            Text(
              text = "2.4 MB · Today",
              style = typography.bodySmall,
              color = colors.onSurfaceVariant,
            )
          },
          trailingContent = {
            SfmStatusBadge(tone = SfmBadgeTone.Warning) {
              Text(text = "Due in 12d", style = typography.labelSmallEmphasized)
            }
          },
          onClick = {},
        )
        SfmListItemCard(
          selected = true,
          headlineContent = {
            Text(text = "PayStub_Dec2026.pdf", style = typography.titleSmallEmphasized)
          },
          supportingContent = {
            Text(text = "Selected state", style = typography.bodySmall)
          },
          onClick = {},
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
