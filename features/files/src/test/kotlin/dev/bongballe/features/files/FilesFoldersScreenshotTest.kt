package dev.bongballe.features.files

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import java.io.File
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
  fun files_folders_subfolder() {
    val root = File("/storage/emulated/0")
    val dcim = File(root, "DCIM")
    val camera = File(dcim, "GPS Map Camera")
    val site2 = File(camera, "Site 2")
    val state = sampleFilesUiState(
      activeLens = FilesLens.FOLDERS,
      viewMode = FilesViewMode.LIST,
      isAtStorageRoot = false,
      currentDirectory = site2,
      breadcrumbs = listOf(
        BreadcrumbSegment("Internal storage", root),
        BreadcrumbSegment("DCIM", dcim),
        BreadcrumbSegment("GPS Map Camera", camera),
        BreadcrumbSegment("Site 2", site2),
      ),
    )
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesTestHost(state = state)
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun files_types() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        FilesTestHost(state = sampleFilesUiState(activeLens = FilesLens.TYPES))
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
