package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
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
@Config(qualifiers = "w412dp-h180dp-xhdpi")
class SfmStatusBadgeTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun statusBadge_invokesOnClick() {
    var clicks = 0
    composeTestRule.setContentWithTheme {
      SfmStatusBadge(tone = SfmBadgeTone.Error, onClick = { clicks++ }) {
        Text("Duplicate", style = MaterialTheme.typography.labelSmallEmphasized)
      }
    }
    composeTestRule.onNodeWithText("Duplicate")
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
      .performClick()
    assertThat(clicks).isEqualTo(1)
  }

  @Test
  fun all_badge_tones() {
    composeTestRule.setContentWithTheme {
      val style = MaterialTheme.typography.labelSmallEmphasized
      Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        SfmStatusBadge(tone = SfmBadgeTone.Neutral) { Text("30d left", style = style) }
        SfmStatusBadge(tone = SfmBadgeTone.Secondary) { Text("Indexed", style = style) }
        SfmStatusBadge(tone = SfmBadgeTone.Warning) { Text("Due in 12d", style = style) }
        SfmStatusBadge(tone = SfmBadgeTone.Error) { Text("Duplicate", style = style) }
        SfmStatusBadge(tone = SfmBadgeTone.Outline) { Text("Download", style = style) }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
