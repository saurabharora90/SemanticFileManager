package dev.bongballe.features.cleanup

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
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
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class CleanupScreenScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun cleanup_screen_populated() {
    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = CleanupUiTest.samplePopulatedState(),
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = {},
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun cleanup_screen_empty() {
    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = CleanupUiState(loaded = true),
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = {},
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun cleanup_screen_all_copies_selected() {
    val base = CleanupUiTest.samplePopulatedState()
    val updatedGroups = base.duplicateGroups.mapIndexed { idx, group ->
      if (idx == 0) {
        group.copy(
          members = group.members.map { member ->
            member.copy(isSelectedForTrash = true)
          },
        )
      } else {
        group
      }
    }
    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = base.copy(duplicateGroups = updatedGroups),
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = {},
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
