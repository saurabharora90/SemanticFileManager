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
class FilesFoldersScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun files_folders_list() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesTestHost(state = sampleFilesUiState(activeLens = FilesLens.FOLDERS, viewMode = FilesViewMode.LIST))
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_folders_grid() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesTestHost(state = sampleFilesUiState(activeLens = FilesLens.FOLDERS, viewMode = FilesViewMode.GRID))
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_multiselect() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesMultiSelectPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_dossiers() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesDossiersPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_dossier_detail() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesDossierDetailPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
