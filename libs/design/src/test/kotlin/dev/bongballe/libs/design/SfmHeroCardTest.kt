package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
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
@Config(qualifiers = "w412dp-h460dp-xhdpi")
class SfmHeroCardTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun actionButton_invokesCallback() {
    var clicks = 0
    composeTestRule.setContentWithTheme {
      SfmHeroCard(
        eyebrow = { SfmHeroCardDefaults.Eyebrow("Upcoming deadline") },
        title = { SfmHeroCardDefaults.Title("Renters insurance renews") },
        actionContent = {
          SfmTonalButton(onClick = { clicks++ }) {
            Text("Add to calendar")
          }
        },
      )
    }
    composeTestRule.onNodeWithText("Add to calendar").performClick()
    assertThat(clicks).isEqualTo(1)
  }

  @Test
  fun hero_card_variants() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmHeroCard(
          containerColor = colors.secondaryContainer,
          contentColor = colors.onSecondaryContainer,
          eyebrow = { SfmHeroCardDefaults.Eyebrow("Upcoming deadline") },
          title = { SfmHeroCardDefaults.Title("Renters insurance renews in 3 weeks") },
          trailingContent = {
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = colors.secondary,
              contentColor = colors.onSecondary,
            ) {
              Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Text("NOV", style = typography.labelSmallEmphasized)
                Text("15", style = typography.titleMediumEmphasized)
              }
            }
          },
          supportingContent = {
            SfmStatusBadge(tone = SfmBadgeTone.Outline) {
              Text("StateFarm_Policy_2026.pdf · p.2", style = typography.labelMedium)
            }
          },
          actionContent = {
            SfmTonalButton(
              onClick = {},
              containerColor = colors.secondary,
              contentColor = colors.onSecondary,
            ) {
              Text("Add to calendar", style = typography.labelLargeEmphasized)
            }
          },
        )
        SfmHeroCard(
          containerColor = colors.tertiaryContainer,
          contentColor = colors.onTertiaryContainer,
          title = { SfmHeroCardDefaults.DisplayMetric("340 MB") },
          subtitle = { SfmHeroCardDefaults.Subtitle("12 duplicates & older versions selected · Always undoable") },
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
