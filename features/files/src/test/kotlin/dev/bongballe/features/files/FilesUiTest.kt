package dev.bongballe.features.files

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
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
class FilesUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun filesContent_switchesLensesTogglesGridAndOpensActionSheetAndRename() {
    var trashedItem: FileEntryItem? = null
    var renamedResult: String? = null
    var emptyTrashConfirmed = false

    composeTestRule.setContentWithTheme {
      var state by remember { mutableStateOf(sampleFilesUiState()) }
      val snackbarHostState = remember { SnackbarHostState() }
      FilesContent(
        state = state,
        contentPadding = PaddingValues(bottom = 84.dp),
        snackbarHostState = snackbarHostState,
        onOpenSettings = {},
        onLensSelect = { lens -> state = state.copy(activeLens = lens) },
        onToggleViewMode = {
          val next = if (state.viewMode == FilesViewMode.LIST) FilesViewMode.GRID else FilesViewMode.LIST
          state = state.copy(viewMode = next)
        },
        onSortSelect = {},
        onBreadcrumbClick = {},
        onFolderClick = {},
        onFileClick = {},
        onMoreClick = { item -> state = state.copy(actionSheetItem = item) },
        onSourceSelect = {},
        onTypeSelect = {},
        onEmptyTrashRequest = { state = state.copy(showEmptyTrashDialog = true) },
        onRestoreTrash = {},
        onDismissActionSheet = { state = state.copy(actionSheetItem = null) },
        onSheetOpen = {},
        onSheetShareClean = {},
        onSheetShare = {},
        onSheetRename = { item -> state = state.copy(actionSheetItem = null, renameTarget = item) },
        onSheetMove = {},
        onSheetCopy = {},
        onSheetAddToDossier = {},
        onSheetDetails = {},
        onSheetTrash = { item ->
          trashedItem = item
          state = state.copy(actionSheetItem = null)
        },
        onRenameConfirm = { _, newName ->
          renamedResult = newName
          state = state.copy(renameTarget = null)
        },
        onRenameDismiss = { state = state.copy(renameTarget = null) },
        onDetailsDismiss = {},
        onPickerNavigateUp = {},
        onPickerOpenFolder = {},
        onPickerConfirm = {},
        onPickerDismiss = {},
        onEmptyTrashConfirm = {
          emptyTrashConfirmed = true
          state = state.copy(showEmptyTrashDialog = false)
        },
        onEmptyTrashDismiss = { state = state.copy(showEmptyTrashDialog = false) },
      )
    }

    composeTestRule.onNodeWithText("Tax Returns").assertIsDisplayed()
    composeTestRule.onNodeWithText("Due in 12d").assertIsDisplayed()
    composeTestRule.onNodeWithText("Duplicate").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Switch to grid view").performClick()
    composeTestRule.onNodeWithContentDescription("Switch to list view").assertIsDisplayed()

    // Open Action Sheet -> Rename dialog -> Submit.
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Share Clean").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move to Trash").assertIsDisplayed()
    composeTestRule.onNodeWithText("Rename").performClick()
    composeTestRule.onNode(hasSetTextAction()).performTextClearance()
    composeTestRule.onNode(hasSetTextAction()).performTextInput("PayStub_Renamed.pdf")
    composeTestRule.onNodeWithText("Save").performClick()
    assertThat(renamedResult).isEqualTo("PayStub_Renamed.pdf")

    // Move to Trash fires immediately without blocking dialog.
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Move to Trash").performClick()
    assertThat(trashedItem?.name).isEqualTo("PayStub_Dec2026.pdf")

    // Switch to Trash lens and confirm Empty Trash dialog.
    composeTestRule.onNodeWithText("Trash").performClick()
    composeTestRule.onNodeWithText("Items are permanently deleted after 30 days").assertIsDisplayed()
    composeTestRule.onNodeWithText("Empty Trash").performClick()
    composeTestRule.onNodeWithText("Empty Trash?").assertIsDisplayed()
    composeTestRule.onAllNodes(hasText("Empty Trash"))[1].performClick()
    assertThat(emptyTrashConfirmed).isTrue()
  }
}
