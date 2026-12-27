package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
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

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h640dp-xhdpi")
class SfmBottomSheetTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun displaysExpandedContentByDefault() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        Text("Sheet action item")
      }
    }

    composeTestRule.onNodeWithText("Sheet action item").assertIsDisplayed()
  }

  @Test
  fun acceptsCustomSheetState() {
    var capturedState: SheetState? = null
    composeTestRule.setContentWithTheme {
      val state = rememberSfmBottomSheetState()
      capturedState = state
      SfmModalBottomSheet(
        onDismissRequest = {},
        sheetState = state,
      ) {
        Text("Custom state sheet")
      }
    }

    composeTestRule.onNodeWithText("Custom state sheet").assertIsDisplayed()
    assertThat(capturedState?.currentValue).isEqualTo(SheetValue.Expanded)
  }

  @Test
  fun expanded_modal_bottom_sheet() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Share Clean",
            style = MaterialTheme.typography.headlineSmallEmphasized,
          )
          Text(
            text = "Review detected personal details before sharing.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    composeTestRule.onNode(isDialog()).captureRoboImage()
  }
}
