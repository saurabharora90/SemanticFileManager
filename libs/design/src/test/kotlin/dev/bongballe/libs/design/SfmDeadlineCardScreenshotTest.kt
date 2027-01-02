package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
@Config(qualifiers = "w412dp-h620dp-xhdpi")
class SfmDeadlineCardScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun deadline_card_variants() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmDeadlineCard(
          eyebrow = { SfmDeadlineCardDefaults.Eyebrow("Upcoming deadline · In 12 days") },
          headerAction = { SfmDeadlineCardDefaults.IgnoreAction(onClick = {}) },
          title = { SfmDeadlineCardDefaults.Title("Sign apartment lease renewal") },
          dateBadge = { SfmDeadlineCardDefaults.DateBadge("JAN", "1") },
          supportingContent = {
            SfmDeadlineCardDefaults.SourceFilePill(
              fileName = "Lease_2027_Final.pdf",
              iconRes = R.drawable.ic_design_pdf,
              onClick = {},
            )
          },
          actionContent = {
            SfmDeadlineCardDefaults.AddToCalendarButton(onClick = {})
          },
        )
        SfmDeadlineCard(
          border = BorderStroke(2.dp, colors.primary),
          eyebrow = { SfmDeadlineCardDefaults.Eyebrow("Upcoming deadline · In 4 days") },
          headerAction = { SfmDeadlineCardDefaults.IgnoreAction(onClick = {}) },
          title = { SfmDeadlineCardDefaults.Title("Auto policy payment") },
          subtitle = { SfmDeadlineCardDefaults.Subtitle("Payment of \$142 due on the 15th.") },
          dateBadge = { SfmDeadlineCardDefaults.DateBadge("JAN", "15") },
          supportingContent = {
            SfmDeadlineCardDefaults.SourceFilePill(
              fileName = "StateFarm_Bill.pdf",
              iconRes = R.drawable.ic_design_pdf,
              onClick = {},
            )
          },
          actionContent = {
            SfmDeadlineCardDefaults.AddToCalendarButton(
              onClick = {},
              modifier = Modifier.fillMaxWidth(),
            )
          },
        )
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
