package dev.bongballe.features.settings

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.design.SfmModalBottomSheet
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
@Config(qualifiers = "w412dp-h780dp-xhdpi")
class IndexInspectorSheetScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun index_inspector_sheet() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        IndexInspectorSheetContent(
          stats = SettingsTestFixtures.sampleStats,
          progress = SettingsTestFixtures.readyUiState.indexProgress,
          embedderResolution = SettingsTestFixtures.readyUiState.embedderResolution,
          onScanAllFilesNow = {},
          onClose = {},
        )
      }
    }
    composeTestRule.onNode(isDialog()).captureRoboImage()
  }
}
