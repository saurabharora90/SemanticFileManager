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
class SfmComparisonTableCardScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun comparison_table_card_differences() {
    composeTestRule.setContentWithTheme {
      Box(modifier = Modifier.padding(16.dp)) {
        SfmComparisonTableCard(
          title = { SfmComparisonTableCardDefaults.Title("Lease version comparison") },
          columnAHeader = { SfmComparisonTableCardDefaults.ColumnHeader("2025") },
          columnBHeader = { SfmComparisonTableCardDefaults.ColumnHeader("2026", emphasized = true) },
          footerContent = {
            SfmActionChipRow {
              SfmActionChipRowDefaults.Chip(
                label = "Compare versions",
                emphasized = true,
                leadingIcon = { SfmActionChipRowDefaults.Icon(R.drawable.ic_design_compare) },
                onClick = {},
              )
            }
          },
        ) {
          SfmComparisonTableCardDefaults.Row(
            label = "Rent",
            valueA = "$2,250/mo",
            valueB = "$2,400/mo",
          )
          SfmComparisonTableCardDefaults.Row(
            label = "Parking",
            valueA = "Included",
            valueB = "Included",
          )
          SfmComparisonTableCardDefaults.Row(
            label = "Pet fee",
            valueA = "$35/mo",
            valueB = "$50/mo",
            showDivider = false,
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
