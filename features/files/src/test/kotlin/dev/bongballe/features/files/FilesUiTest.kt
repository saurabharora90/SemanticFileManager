package dev.bongballe.features.files

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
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
      TestFilesHost(
        onTrash = { trashedItem = it },
        onRename = { renamedResult = it },
        onEmptyTrash = { emptyTrashConfirmed = true },
      )
    }

    composeTestRule.onNodeWithText("Tax Returns").assertIsDisplayed()
    composeTestRule.onNodeWithText("Due in 12d").assertIsDisplayed()
    composeTestRule.onNodeWithText("Duplicate").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Switch to grid view").performClick()
    composeTestRule.onNodeWithContentDescription("Switch to list view").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Open").assertDoesNotExist()
    composeTestRule.onNodeWithText("Share Clean").assertIsDisplayed()
    composeTestRule.onNodeWithText("Share").assertIsDisplayed()
    composeTestRule.onNodeWithText("Rename").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move to folder").assertIsDisplayed()
    composeTestRule.onNodeWithText("Copy to...").assertIsDisplayed()
    composeTestRule.onNodeWithText("Add to Dossier").assertIsDisplayed()
    composeTestRule.onNodeWithText("File details").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move to Trash").assertIsDisplayed()
    composeTestRule.onNodeWithText("Rename").performClick()
    composeTestRule.onNode(hasSetTextAction()).performTextClearance()
    composeTestRule.onNode(hasSetTextAction()).performTextInput("PayStub_Renamed.pdf")
    composeTestRule.onNodeWithText("Save").performClick()
    assertThat(renamedResult).isEqualTo("PayStub_Renamed.pdf")

    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Move to Trash").performClick()
    assertThat(trashedItem?.name).isEqualTo("PayStub_Dec2026.pdf")

    composeTestRule.onNodeWithText("Trash").performClick()
    composeTestRule.onNodeWithText("Items are permanently deleted after 30 days").assertIsDisplayed()
    composeTestRule.onNodeWithText("Old Scans").assertIsDisplayed()
    composeTestRule.onNodeWithText("Folder · 4.0 MB · Deleted 5d ago").assertIsDisplayed()
    composeTestRule.onNodeWithText("Empty Trash").performClick()
    composeTestRule.onNodeWithText("Empty Trash?").assertIsDisplayed()
    composeTestRule.onAllNodes(hasText("Empty Trash"))[1].performClick()
    assertThat(emptyTrashConfirmed).isTrue()
  }

  @Test
  fun filesContent_folderActionSheetHidesOpenAndShareAndMovesFolderToTrash() {
    var trashedItem: FileEntryItem? = null

    composeTestRule.setContentWithTheme {
      TestFilesHost(onTrash = { trashedItem = it })
    }

    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").performClick()
    composeTestRule.onNodeWithText("Open").assertDoesNotExist()
    composeTestRule.onNodeWithText("Share Clean").assertDoesNotExist()
    composeTestRule.onNodeWithText("Share").assertDoesNotExist()
    composeTestRule.onNodeWithText("Add to Dossier").assertDoesNotExist()
    composeTestRule.onNodeWithText("Rename").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move to folder").assertIsDisplayed()
    composeTestRule.onNodeWithText("Copy to...").assertIsDisplayed()
    composeTestRule.onNodeWithText("Folder details").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move to Trash").performClick()

    assertThat(trashedItem?.name).isEqualTo("Tax Returns")
    assertThat(trashedItem?.isDirectory).isTrue()
  }

  @Test
  fun filesContent_folderOnlyMultiSelectDisablesShareAndEnablesTrash() {
    var batchTrashed = false

    composeTestRule.setContentWithTheme {
      TestFilesHost(onBatchTrash = { batchTrashed = true })
    }

    composeTestRule.onNodeWithText("Tax Returns").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Share").assertIsNotEnabled()
    composeTestRule.onNodeWithContentDescription("Move selected to Trash").assertIsEnabled()
    composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()
    assertThat(batchTrashed).isTrue()
  }

  @Test
  fun filesContent_longPressMultiSelectAndFloatingToolbarActions() {
    var batchShared = false
    var batchTrashed = false

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        onBatchShare = { batchShared = true },
        onBatchTrash = { batchTrashed = true },
      )
    }

    composeTestRule.onNodeWithText("Lease_2027_Final.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Share").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move").assertIsDisplayed()
    composeTestRule.onNodeWithText("Copy").assertIsDisplayed()

    composeTestRule.onNodeWithText("Select all").performClick()
    composeTestRule.onNodeWithText("6 selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Share").performClick()
    assertThat(batchShared).isTrue()

    composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()
    assertThat(batchTrashed).isTrue()
  }

  @Test
  fun filesContent_opensDossiersBentoAndDetailWithFilterAndPin() {
    var pinToggled = false
    var askClicked = false

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        onPinToggle = { pinToggled = true },
        onAskDossier = { askClicked = true },
      )
    }

    composeTestRule.onNodeWithText("Dossiers").performClick()
    composeTestRule.onNodeWithText("340.0 MB reclaimable · Review").assertIsDisplayed()
    composeTestRule.onNodeWithText("Apartment").assertIsDisplayed()
    composeTestRule.onNodeWithText("2026 Taxes").assertIsDisplayed()

    composeTestRule.onNodeWithText("Apartment").performClick()
    composeTestRule.onNodeWithText("4 files across 3 folders · Zero files moved").assertIsDisplayed()
    composeTestRule.onNodeWithText("Add to calendar").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Unpin dossier").performClick()
    assertThat(pinToggled).isTrue()

    composeTestRule.onNodeWithText("Ask about Apartment...").performClick()
    assertThat(askClicked).isTrue()
  }

  @Test
  fun filesContent_preservesDossiersScrollPositionAfterOpeningAndClosingDetail() {
    val manyDossiers = (1..16).map { index ->
      DossierCardUiModel(
        id = "dos-$index",
        name = "Project $index",
        isPinned = index == 1,
        fileCount = 3,
        folderCount = 2,
        sourceLabels = listOf("Documents", "Download"),
        deadline = null,
        files = sampleFiles().take(2),
      )
    }
    val initialState = sampleFilesUiState(activeLens = FilesLens.DOSSIERS).copy(dossiers = manyDossiers)

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = initialState)
    }

    composeTestRule.onNode(
      hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
    ).performScrollToNode(hasText("Project 15"))
    composeTestRule.onNodeWithText("Project 15").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithContentDescription("Back to dossiers").assertIsDisplayed().performClick()

    composeTestRule.onNodeWithText("Project 15").assertIsDisplayed()
  }

  @Composable
  private fun TestFilesHost(
    initialState: FilesUiState = sampleFilesUiState(),
    onTrash: (FileEntryItem) -> Unit = {},
    onRename: (String) -> Unit = {},
    onEmptyTrash: () -> Unit = {},
    onBatchShare: () -> Unit = {},
    onBatchTrash: () -> Unit = {},
    onPinToggle: () -> Unit = {},
    onAskDossier: () -> Unit = {},
  ) {
    var state by remember { mutableStateOf(initialState) }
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
      onItemLongClick = { item -> state = state.copy(selectedPaths = setOf(item.relativePath)) },
      onMoreClick = { item -> state = state.copy(actionSheetItem = item) },
      onClearSelection = { state = state.copy(selectedPaths = emptySet()) },
      onToggleSelectAll = {
        val all = state.visibleSelectableItems.map { it.relativePath }.toSet()
        state = state.copy(selectedPaths = if (state.selectedPaths.containsAll(all)) emptySet() else all)
      },
      onBatchShare = onBatchShare,
      onBatchMove = {},
      onBatchCopy = {},
      onBatchTrash = onBatchTrash,
      onTypeSelect = {},
      onReviewReclaimable = {},
      onDossierClick = { dossier -> state = state.copy(activeDossierId = dossier.id) },
      onDossierBack = { state = state.copy(activeDossierId = null) },
      onDossierTogglePin = onPinToggle,
      onDossierRenameClick = {},
      onDossierFilterSelect = { filter -> state = state.copy(activeDossierFilter = filter) },
      onDossierAddToCalendar = {},
      onAskAboutDossier = onAskDossier,
      onEmptyTrashRequest = { state = state.copy(showEmptyTrashDialog = true) },
      onRestoreTrash = {},
      onDismissActionSheet = { state = state.copy(actionSheetItem = null) },
      onSheetShareClean = {},
      onSheetShare = {},
      onSheetRename = { item -> state = state.copy(actionSheetItem = null, renameTarget = item) },
      onSheetMove = {},
      onSheetCopy = {},
      onSheetAddToDossier = {},
      onSheetRemoveFromDossier = {},
      onSheetDetails = {},
      onSheetTrash = { item ->
        onTrash(item)
        state = state.copy(actionSheetItem = null)
      },
      onRenameConfirm = { _, newName ->
        onRename(newName)
        state = state.copy(renameTarget = null)
      },
      onRenameDismiss = { state = state.copy(renameTarget = null) },
      onDetailsDismiss = {},
      onAddToExistingDossier = { _, _ -> },
      onCreateDossierWithItem = { _, _ -> },
      onAddToDossierDismiss = {},
      onRenameDossierConfirm = { _, _ -> },
      onRenameDossierDismiss = {},
      onPickerNavigateUp = {},
      onPickerOpenFolder = {},
      onPickerConfirm = {},
      onPickerDismiss = {},
      onEmptyTrashConfirm = {
        onEmptyTrash()
        state = state.copy(showEmptyTrashDialog = false)
      },
      onEmptyTrashDismiss = { state = state.copy(showEmptyTrashDialog = false) },
    )
  }
}
