package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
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
class SfmTimelineCardScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun timeline_card_milestones() {
    composeTestRule.setContentWithTheme {
      Box(modifier = Modifier.padding(16.dp)) {
        SfmTimelineCard(
          title = { SfmTimelineCardDefaults.Title("Lease renewal timeline") },
          footerContent = {
            SfmActionChipRow {
              SfmActionChipRowDefaults.Chip(
                label = "Add to calendar",
                emphasized = true,
                leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_calendar_add) },
                onClick = {},
              )
            }
          },
        ) {
          SfmTimelineCardDefaults.Entry(
            dateLabel = "Nov 15, 2026",
            title = "Sign renewal addendum",
            detail = "Required to keep the current garage parking rate.",
          )
          SfmTimelineCardDefaults.Entry(
            dateLabel = "Dec 1, 2026",
            title = "Notice deadline if vacating",
            detail = "30 days written notice required by lease section 4.",
          )
          SfmTimelineCardDefaults.Entry(
            dateLabel = "Jan 1, 2027",
            title = "New lease term begins",
            isLast = true,
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
