package dev.bongballe.libs.design

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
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
@Config(qualifiers = "w412dp-h240dp-xhdpi")
class SfmChipsTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun chip_row_selected_and_unselected() {
    val chips = listOf("Folders", "Collections", "Types", "Trash")
    composeTestRule.setContentWithTheme {
      SfmChipRow(contentPadding = PaddingValues(16.dp)) {
        items(chips) { label ->
          val selected = label == "Folders"
          SfmFilterChip(selected = selected, onClick = {}) {
            SfmFilterChipDefaults.Label(text = label, selected = selected)
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
