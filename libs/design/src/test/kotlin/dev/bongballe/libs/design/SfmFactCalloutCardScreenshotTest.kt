package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
@Config(qualifiers = "w412dp-h520dp-xhdpi")
class SfmFactCalloutCardScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun fact_callout_card_variants() {
    composeTestRule.setContentWithTheme {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmFactCalloutCard(
          label = { SfmFactCalloutCardDefaults.Label("Monthly rent") },
          value = { SfmFactCalloutCardDefaults.Value("$2,400") },
          subtitle = { SfmFactCalloutCardDefaults.Subtitle("Due on the 1st of every month starting Jan 2027.") },
        )
        SfmFactCalloutCard(
          label = { SfmFactCalloutCardDefaults.Label("Security deposit") },
          trailingBadge = {
            SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
              Text(text = "Verified", style = MaterialTheme.typography.labelSmallEmphasized)
            }
          },
          value = { SfmFactCalloutCardDefaults.Value("$2,400 refundable") },
          subtitle = { SfmFactCalloutCardDefaults.Subtitle("Returned within 21 days after move-out inspection.") },
          footerContent = {
            SfmActionChipRow {
              SfmActionChipRowDefaults.Chip(
                label = "Share clean",
                emphasized = true,
                leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_share_clean) },
                onClick = {},
              )
              SfmActionChipRowDefaults.Chip(
                label = "Open p.2",
                leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_open_in_new) },
                onClick = {},
              )
            }
          },
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
