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
@Config(qualifiers = "w412dp-h640dp-xhdpi")
class ExcludedFoldersSheetScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun excluded_folders_sheet() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        ExcludedFoldersSheetContent(
          excludedDirs = listOf(
            "DCIM/Work",
            "Download/Archive",
            "Documents/Drafts",
            "Pictures/Screenshots",
            "Movies/Raw",
            "Music/Podcasts",
            "Backups/Old",
          ),
          onAddFolder = {},
          onRemoveFolder = {},
          onClose = {},
        )
      }
    }
    composeTestRule.onNode(isDialog()).captureRoboImage()
  }
}
