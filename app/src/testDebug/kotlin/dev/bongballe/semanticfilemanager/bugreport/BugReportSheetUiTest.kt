package dev.bongballe.semanticfilemanager.bugreport

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class BugReportSheetUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun capturingState_showsProgressMessage() {
    composeTestRule.setContentWithTheme {
      BugReportSheetContent(
        state = BugReportUiState.Capturing,
        onNoteChange = {},
        onToggleScreenshot = {},
        onToggleLogs = {},
        onSaveToDownloads = {},
        onShareFiles = {},
        onDismiss = {},
      )
    }

    composeTestRule.onNodeWithText("Report a bug").assertIsDisplayed()
    composeTestRule.onNodeWithText("Debug").assertIsDisplayed()
    composeTestRule.onNodeWithText("Capturing screenshot and logs...").assertIsDisplayed()
  }

  @Test
  fun readyState_disablesActionsWhenNoAttachmentSelectedAndInvokesSaveCallback() {
    var note = ""
    var saveClicks = 0
    composeTestRule.setContentWithTheme {
      BugReportSheetContent(
        state = BugReportUiState.Ready(
          draft = createTestBugReportDraft(),
          includeScreenshot = false,
          includeLogs = false,
        ),
        onNoteChange = { note = it },
        onToggleScreenshot = {},
        onToggleLogs = {},
        onSaveToDownloads = { saveClicks++ },
        onShareFiles = {},
        onDismiss = {},
      )
    }

    composeTestRule.onNodeWithText("Save to Downloads").performScrollTo().assertIsNotEnabled()
    composeTestRule.onNodeWithText("Share").performScrollTo().assertIsNotEnabled()
    composeTestRule.onNodeWithText("What went wrong? (optional)").performScrollTo().performTextInput("Bug!")
    assertThat(note).isEqualTo("Bug!")
    assertThat(saveClicks).isEqualTo(0)
  }

  @Test
  fun savedAndErrorStates_renderFeedbackAndTriggerSave() {
    var saveClicks = 0
    var shareClicks = 0
    composeTestRule.setContentWithTheme {
      BugReportSheetContent(
        state = BugReportUiState.Ready(
          draft = createTestBugReportDraft(),
          savedResult = ExportResult(
            directoryLabel = "Downloads/SemanticFileManager-Reports",
            savedFileNames = listOf(
              "sfm-bug-20261228-081500-screenshot.png",
              "sfm-bug-20261228-081500-logcat.txt",
            ),
          ),
          errorMessage = "Disk almost full",
        ),
        onNoteChange = {},
        onToggleScreenshot = {},
        onToggleLogs = {},
        onSaveToDownloads = { saveClicks++ },
        onShareFiles = { shareClicks++ },
        onDismiss = {},
      )
    }

    composeTestRule.onNodeWithText("Saved to Downloads/SemanticFileManager-Reports")
      .performScrollTo()
      .assertIsDisplayed()
    composeTestRule.onNodeWithText("Disk almost full").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Save to Downloads").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Share").performScrollTo().performClick()
    assertThat(saveClicks).isEqualTo(1)
    assertThat(shareClicks).isEqualTo(1)
  }
}
