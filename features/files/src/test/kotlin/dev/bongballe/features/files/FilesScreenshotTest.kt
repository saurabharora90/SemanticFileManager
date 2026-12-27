package dev.bongballe.features.files

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class FilesScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun files_folders_list() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesFoldersListPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_folders_grid() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesFoldersGridPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_action_sheet() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesActionSheetPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_trash() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesTrashPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_sources() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesSourcesPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
