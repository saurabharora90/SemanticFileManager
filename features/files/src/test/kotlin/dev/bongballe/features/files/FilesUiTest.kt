package dev.bongballe.features.files

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.ImageRequest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.bongballe.libs.design.FilePreviewKeyer
import dev.bongballe.libs.design.FilePreviewRequest
import dev.bongballe.libs.design.FileThumbnailFetcher
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmImageViewerDefaults
import dev.bongballe.libs.design.SfmImageViewerItem
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.screenshot.setContentWithTheme
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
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

    composeTestRule.onNodeWithContentDescription("Switch to list view").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").assertDoesNotExist()

    composeTestRule.onNodeWithContentDescription("Switch to list view").performClick()
    composeTestRule.onNodeWithContentDescription("Switch to grid view").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Switch to grid view").performClick()
    composeTestRule.onNodeWithContentDescription("Switch to list view").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").assertDoesNotExist()

    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Rename").performClick()
    composeTestRule.onNode(hasSetTextAction()).performTextClearance()
    composeTestRule.onNode(hasSetTextAction()).performTextInput("PayStub_Renamed.pdf")
    composeTestRule.onNodeWithText("Save").performClick()
    assertThat(renamedResult).isEqualTo("PayStub_Renamed.pdf")

    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").assertDoesNotExist()
    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Move to Trash").performClick()
    composeTestRule.waitForIdle()
    assertThat(trashedItem?.name).isEqualTo("PayStub_Dec2026.pdf")

    composeTestRule.onNodeWithText("Trash").performClick()
    composeTestRule.onNodeWithText("Empty Trash").performClick()
    composeTestRule.onNodeWithText("Empty Trash?").assertIsDisplayed()
    composeTestRule.onAllNodes(hasText("Empty Trash"))[1].performClick()
    assertThat(emptyTrashConfirmed).isTrue()
  }

  @Test
  fun filesContent_folderActionSheetMovesFolderToTrash() {
    var trashedItem: FileEntryItem? = null

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = sampleFilesUiState(viewMode = FilesViewMode.LIST),
        onTrash = { trashedItem = it },
      )
    }

    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").performClick()
    composeTestRule.onNodeWithText("Move to Trash").performClick()
    composeTestRule.waitForIdle()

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

    composeTestRule.onNodeWithText("Select all").performClick()
    composeTestRule.onNodeWithText("6 selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Share").performClick()
    assertThat(batchShared).isTrue()

    composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()
    assertThat(batchTrashed).isTrue()
  }

  @Test
  fun filesContent_longPressPreservesRowHeightsForFoldersAndFiles() {
    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = sampleFilesUiState(viewMode = FilesViewMode.LIST))
    }

    val folderHeightBefore = composeTestRule.onNodeWithText("Tax Returns").getBoundsInRoot().height
    val fileHeightBefore = composeTestRule.onNodeWithText("Lease_2027_Final.pdf").getBoundsInRoot().height

    composeTestRule.onNodeWithText("Lease_2027_Final.pdf").performTouchInput { longClick() }
    composeTestRule.waitForIdle()

    val folderHeightAfter = composeTestRule.onNodeWithText("Tax Returns").getBoundsInRoot().height
    val fileHeightAfter = composeTestRule.onNodeWithText("Lease_2027_Final.pdf").getBoundsInRoot().height

    assertThat(folderHeightAfter).isEqualTo(folderHeightBefore)
    assertThat(fileHeightAfter).isEqualTo(fileHeightBefore)
  }

  @Test
  fun filesContent_foldersGridModeSupportsMoreActionsAndSelection() {
    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = sampleFilesUiState(
          activeLens = FilesLens.FOLDERS,
          viewMode = FilesViewMode.GRID,
        ),
      )
    }

    val taxBounds = composeTestRule.onNodeWithText("Tax Returns").getBoundsInRoot()
    val receiptsBounds = composeTestRule.onNodeWithText("Receipts").getBoundsInRoot()
    assertThat(taxBounds.top).isEqualTo(receiptsBounds.top)
    assertThat(receiptsBounds.left.value).isGreaterThan(taxBounds.left.value)

    val leaseBounds = composeTestRule.onNodeWithText("Lease_2027_Final.pdf").getBoundsInRoot()
    val payStubBounds = composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").getBoundsInRoot()
    val policyBounds = composeTestRule.onNodeWithText("StateFarm_Policy_2026.pdf").getBoundsInRoot()
    val boardingBounds = composeTestRule.onNodeWithText("BoardingPass_SFO.png").getBoundsInRoot()
    assertThat(payStubBounds.top).isEqualTo(leaseBounds.top)
    assertThat(policyBounds.top).isEqualTo(leaseBounds.top)
    assertThat(payStubBounds.left.value).isGreaterThan(leaseBounds.left.value)
    assertThat(policyBounds.left.value).isGreaterThan(payStubBounds.left.value)
    assertThat(boardingBounds.top.value).isGreaterThan(leaseBounds.top.value)

    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").assertDoesNotExist()

    composeTestRule.onNodeWithText("Tax Returns").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").assertIsDisplayed()

    composeTestRule.onNodeWithText("Receipts").performClick()
    composeTestRule.onNodeWithText("2 selected").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").assertDoesNotExist()

    composeTestRule.onNodeWithText("Receipts").performClick()
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").performClick()
    composeTestRule.onNodeWithText("Move to Trash").assertIsDisplayed()
    composeTestRule.onNodeWithText("1 selected").assertDoesNotExist()
  }

  @Test
  fun filesContent_emptyDossiersShowsProgressOnlyWhileIndexing() {
    val stateHolder = TestFilesStateHolder(
      sampleFilesUiState(activeLens = FilesLens.DOSSIERS).copy(
        dossiers = emptyList(),
        indexProgress = IndexProgress.Indexing(processedCount = 12, totalCount = 40),
      ),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(stateOverride = stateHolder)
    }

    val progressBar = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
    composeTestRule.onNode(progressBar).assertIsDisplayed()
    composeTestRule.onNodeWithText("reclaimable", substring = true, ignoreCase = true).assertDoesNotExist()

    composeTestRule.runOnUiThread {
      stateHolder.value = stateHolder.value.copy(indexProgress = IndexProgress.Idle)
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNode(progressBar).assertDoesNotExist()
  }

  @Test
  fun filesContent_opensDossierDetailAndDispatchesPinAndAskCallbacks() {
    var pinToggled = false
    var askClicked = false

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        onPinToggle = { pinToggled = true },
        onAskDossier = { askClicked = true },
      )
    }

    composeTestRule.onNodeWithText("Collections").performClick()
    composeTestRule.onNodeWithText("Apartment").performClick()
    composeTestRule.onNodeWithContentDescription("Unpin collection").performClick()
    assertThat(pinToggled).isTrue()

    composeTestRule.onNodeWithText("Ask about Apartment...").performClick()
    assertThat(askClicked).isTrue()
  }

  @Test
  fun filesContent_mergePillOpensSheetTogglesSelectionValidatesNameAndConfirms() {
    var confirmedIds: List<String>? = null
    var confirmedName: String? = null
    val fullState = sampleFilesUiState(activeLens = FilesLens.DOSSIERS)
    val stateHolder = TestFilesStateHolder(fullState.copy(dossiers = fullState.dossiers.take(1)))

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        stateOverride = stateHolder,
        onMergeConfirm = { ids, name ->
          confirmedIds = ids
          confirmedName = name
        },
      )
    }

    composeTestRule.onNodeWithText("Merge").assertDoesNotExist()

    composeTestRule.runOnUiThread {
      stateHolder.value = fullState
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("4 collections").assertIsDisplayed()
    composeTestRule.onNodeWithText("Merge")
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
      .assertIsDisplayed()
      .performClick()
    composeTestRule.waitForIdle()

    val mergeButtonMatcher = hasText("Merge") and hasAnyAncestor(isDialog())
    composeTestRule.onNodeWithText("Merge collections").assertIsDisplayed()
    composeTestRule.onNodeWithText("Select at least 2 collections. Files stay in their folders.").assertIsDisplayed()
    composeTestRule.onNode(mergeButtonMatcher).assertIsNotEnabled()

    composeTestRule.onNode(hasText("Apartment") and isToggleable()).performClick()
    composeTestRule.onNode(hasText("2026 Taxes") and isToggleable()).performClick()
    composeTestRule.onNodeWithText("Combining 2 collections · 11 files").assertIsDisplayed()
    composeTestRule.onNodeWithText("Merge (2)").assertIsEnabled()

    // Deselecting drops back below 2 and disables confirm.
    composeTestRule.onNode(hasText("2026 Taxes") and isToggleable()).performClick()
    composeTestRule.onNode(mergeButtonMatcher).assertIsNotEnabled()
    composeTestRule.onNode(hasText("2026 Taxes") and isToggleable()).performClick()

    // Blank name disables confirm and ignores IME Done; non-blank name enables and submits via IME Done.
    composeTestRule.onNode(hasSetTextAction()).performTextClearance()
    composeTestRule.onNodeWithText("Merge (2)").assertIsNotEnabled()
    composeTestRule.onNode(hasSetTextAction()).performImeAction()
    composeTestRule.waitForIdle()
    assertThat(confirmedIds).isNull()
    composeTestRule.onNodeWithText("Merge collections").assertIsDisplayed()

    composeTestRule.onNode(hasSetTextAction()).performTextInput("Home & Taxes")
    composeTestRule.onNodeWithText("Merge (2)").assertIsEnabled()
    composeTestRule.onNode(hasSetTextAction()).performImeAction()
    composeTestRule.waitForIdle()

    assertThat(confirmedIds).containsExactly("dos-apt", "dos-tax").inOrder()
    assertThat(confirmedName).isEqualTo("Home & Taxes")
  }

  @Test
  fun filesContent_dossierDetailOverflowShowsMergeOnlyWhenMultipleDossiersAndAnchorsActive() {
    val fullState = sampleFilesUiState(activeLens = FilesLens.DOSSIERS, activeDossierId = "dos-tax")
    val singleDossier = fullState.dossiers.first { it.id == "dos-tax" }
    val stateHolder = TestFilesStateHolder(fullState.copy(dossiers = listOf(singleDossier)))

    composeTestRule.setContentWithTheme {
      TestFilesHost(stateOverride = stateHolder)
    }

    composeTestRule.onNodeWithContentDescription("Collection options").performClick()
    composeTestRule.onNodeWithText("Rename collection").assertIsDisplayed()
    composeTestRule.onNodeWithText("Merge collections").assertDoesNotExist()

    // Dismiss dropdown before updating state.
    composeTestRule.onNodeWithText("Rename collection").performClick()
    composeTestRule.runOnUiThread {
      stateHolder.value = fullState
      Snapshot.sendApplyNotifications()
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithContentDescription("Collection options").performClick()
    composeTestRule.onNodeWithText("Merge collections").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()

    val anchorRow = composeTestRule.onNode(hasText("2026 Taxes") and isToggleable())
    val otherRow = composeTestRule.onNode(hasText("Apartment") and isToggleable())
    anchorRow.assertIsOn()
    otherRow.assertIsOff()
    assertThat(anchorRow.getBoundsInRoot().top.value).isLessThan(otherRow.getBoundsInRoot().top.value)
    composeTestRule.onNode(hasSetTextAction() and hasText("2026 Taxes")).assertIsDisplayed()
  }

  @Test
  fun filesContent_dossierDetailDeleteMenuOpensConfirmationAndDispatchesConfirm() {
    var deletedDossierId: String? = null
    val state = sampleFilesUiState(
      activeLens = FilesLens.DOSSIERS,
      activeDossierId = "dos-apt",
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = state,
        onDeleteDossierConfirm = { deletedDossierId = it },
      )
    }

    composeTestRule.onNodeWithContentDescription("Collection options").performClick()
    composeTestRule.onNodeWithText("Move all files to Trash").assertIsDisplayed().performClick()

    composeTestRule.onNodeWithText("Move all files to Trash?").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "Move all 4 files in \"Apartment\" to Trash? Files stay in Trash for 30 days.",
    ).assertIsDisplayed()

    composeTestRule.onNodeWithText("Move to Trash").performClick()
    assertThat(deletedDossierId).isEqualTo("dos-apt")
  }

  @Test
  fun filesContent_dossierDetailHidesFilterRowWhenOnlyOneTypeAndOneSource() {
    val singleTypeFiles = sampleFiles().filter { it.name.endsWith(".pdf") }
    val singleDossier = DossierCardUiModel(
      id = "dos-single",
      name = "Leases",
      isPinned = false,
      fileCount = singleTypeFiles.size,
      folderCount = 1,
      sourceLabels = listOf("Download"),
      deadline = null,
      files = singleTypeFiles,
    )
    val state = sampleFilesUiState(
      activeLens = FilesLens.DOSSIERS,
      activeDossierId = "dos-single",
    ).copy(dossiers = listOf(singleDossier))

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = state)
    }

    composeTestRule.onNodeWithText("All (${singleTypeFiles.size})").assertDoesNotExist()
    composeTestRule.onNodeWithText("PDFs").assertDoesNotExist()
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
    composeTestRule.onNodeWithContentDescription("Back to collections").assertIsDisplayed().performClick()

    composeTestRule.onNodeWithText("Project 15").assertIsDisplayed()
  }

  @Test
  fun filesContent_folderDetailsDialogOmitsSizeWhenUnknown() {
    val unknownFolder = sampleFolders()[0].copy(
      name = "Restricted",
      relativePath = "Android/data",
      sizeBytes = null,
    )
    val state = sampleFilesUiState(viewMode = FilesViewMode.LIST).copy(
      folders = listOf(sampleFolders()[0], unknownFolder),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = state)
    }

    // Known-size folder shows size in details dialog.
    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").performClick()
    composeTestRule.onNodeWithText("Folder details").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Items").assertIsDisplayed()
    composeTestRule.onNodeWithText("8 items").assertIsDisplayed()
    composeTestRule.onNodeWithText("Size").assertIsDisplayed()
    composeTestRule.onNodeWithText("14.2 MB").assertIsDisplayed()
    composeTestRule.onNodeWithText("Done").performClick()

    // Unknown-size folder omits size in details dialog.
    composeTestRule.onNodeWithContentDescription("More actions for Restricted").performClick()
    composeTestRule.onNodeWithText("Folder details").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Items").assertIsDisplayed()
    composeTestRule.onNodeWithText("Size").assertDoesNotExist()
    composeTestRule.onNodeWithText("Done").performClick()
  }

  @Test
  fun filesContent_sortPillAppearsOnFoldersHeaderAndFilesOnlyHeader() {
    var selectedSort: FilesSortOrder? = null
    val foldersOnlyState = sampleFilesUiState().copy(files = emptyList())

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = foldersOnlyState,
        onSortSelect = { selectedSort = it },
      )
    }

    composeTestRule.onNode(hasText("Folders") and !hasClickAction()).assertIsDisplayed()
    composeTestRule.onAllNodes(hasText("Files")).assertCountEquals(1)
    composeTestRule.onNodeWithText("Newest").performClick()
    composeTestRule.onNodeWithText("Largest").performClick()
    assertThat(selectedSort).isEqualTo(FilesSortOrder.LARGEST)
    composeTestRule.onNodeWithText("Largest").assertIsDisplayed()
  }

  @Test
  fun filesContent_sortPillAppearsOnFilesHeaderWhenNoFoldersExist() {
    var selectedSort: FilesSortOrder? = null
    val filesOnlyState = sampleFilesUiState().copy(folders = emptyList())

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = filesOnlyState,
        onSortSelect = { selectedSort = it },
      )
    }

    composeTestRule.onNode(hasText("Folders") and !hasClickAction()).assertDoesNotExist()
    composeTestRule.onAllNodes(hasText("Files")).assertCountEquals(2)
    composeTestRule.onNodeWithText("Newest").performClick()
    composeTestRule.onNodeWithText("Name").performClick()
    assertThat(selectedSort).isEqualTo(FilesSortOrder.NAME)
  }

  @OptIn(DelicateCoilApi::class)
  @Test
  fun filesContent_gridLoadedImageHidesFilenameAndExposesContentDescription() {
    val tempDir = Files.createTempDirectory("sfm_grid_img_test").toFile()
    val imageLoader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
      .diskCache { null }
      .components {
        add(FilePreviewKeyer())
        add(FileThumbnailFetcher.Factory(Dispatchers.IO))
      }
      .build()
    SingletonImageLoader.setUnsafe(imageLoader)
    try {
      val pngFile = File(tempDir, "Sunset.png")
      val bitmap = createBitmap(64, 64)
      bitmap.eraseColor(Color.RED)
      pngFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
      bitmap.recycle()
      val imageSize = pngFile.length()
      val state = sampleFilesUiState(
        activeLens = FilesLens.FOLDERS,
        viewMode = FilesViewMode.GRID,
      ).copy(
        folders = emptyList(),
        files = listOf(
          FileEntryItem(
            file = pngFile,
            documentId = DocumentId("Download/Sunset.png"),
            name = "Sunset.png",
            isDirectory = false,
            documentType = DocumentType.IMAGE,
            sizeBytes = imageSize,
            childCount = null,
            lastModifiedEpochMillis = TEST_NOW_MILLIS,
            parentLabel = "Download",
            relativePath = "Download/Sunset.png",
          ),
        ),
      )

      composeTestRule.setContent {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surface) {
            TestFilesHost(initialState = state)
          }
        }
      }

      composeTestRule.waitUntil(timeoutMillis = 5_000L) {
        composeTestRule.onAllNodesWithContentDescription("Sunset.png").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithText("Sunset.png").assertDoesNotExist()
      composeTestRule.onNodeWithText(formatByteSize(imageSize)).assertIsDisplayed()
    } finally {
      SingletonImageLoader.reset()
      imageLoader.shutdown()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun filesContent_subfolderFocusHidesLensChipsShowsBreadcrumbEndAndTopBarSort() {
    var navigatedUp = 0
    var breadcrumbClicked: File? = null
    var selectedSort: FilesSortOrder? = null
    val root = File("/storage/emulated/0")
    val dcim = File(root, "DCIM")
    val camera = File(dcim, "GPS Map Camera")
    val site2 = File(camera, "Site 2")
    val state = sampleFilesUiState(
      isAtStorageRoot = false,
      currentDirectory = site2,
      breadcrumbs = listOf(
        BreadcrumbSegment("Internal storage", root),
        BreadcrumbSegment("DCIM", dcim),
        BreadcrumbSegment("GPS Map Camera", camera),
        BreadcrumbSegment("Site 2", site2),
      ),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = state,
        onNavigateUp = { navigatedUp++ },
        onBreadcrumbClick = { breadcrumbClicked = it },
        onSortSelect = { selectedSort = it },
      )
    }

    composeTestRule.onNodeWithText("Collections").assertDoesNotExist()
    composeTestRule.onNodeWithText("Types").assertDoesNotExist()
    composeTestRule.onNodeWithText("85.2 GB used of 128.0 GB").assertDoesNotExist()

    val inHorizontalScroll = androidx.compose.ui.test.hasAnyAncestor(
      SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
    )
    composeTestRule.onNode(hasText("Site 2") and inHorizontalScroll).assertIsDisplayed()
    composeTestRule.onNode(hasText("Site 2") and !inHorizontalScroll).assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Sort by Newest").performClick()
    composeTestRule.onNodeWithText("Largest").performClick()
    assertThat(selectedSort).isEqualTo(FilesSortOrder.LARGEST)

    composeTestRule.onNodeWithContentDescription("Parent folder").performClick()
    assertThat(navigatedUp).isEqualTo(1)

    composeTestRule.onNodeWithContentDescription("Internal storage root").performClick()
    assertThat(breadcrumbClicked).isEqualTo(root)
  }

  @Test
  fun filesContent_scrollingDownCollapsesTopHeaderWhileKeepingBreadcrumbPinned() {
    val manyFiles = (1..25).map { index ->
      FileEntryItem(
        file = File("/storage/emulated/0/Document_$index.pdf"),
        documentId = DocumentId("Document_$index.pdf"),
        name = "Document_$index.pdf",
        isDirectory = false,
        documentType = DocumentType.PDF,
        sizeBytes = index * 100_000L,
        childCount = null,
        lastModifiedEpochMillis = TEST_NOW_MILLIS,
        parentLabel = "Internal storage",
        relativePath = "Document_$index.pdf",
      )
    }
    val state = sampleFilesUiState(isAtStorageRoot = true).copy(
      folders = emptyList(),
      files = manyFiles,
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = state)
    }

    val homeBefore = composeTestRule.onNodeWithContentDescription("Internal storage root").getBoundsInRoot()
    composeTestRule.onNode(
      hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
    ).performTouchInput { swipeUp() }
    composeTestRule.waitForIdle()

    val homeAfter = composeTestRule.onNodeWithContentDescription("Internal storage root").getBoundsInRoot()
    assertThat(homeAfter.top.value).isLessThan(homeBefore.top.value)
    composeTestRule.onNodeWithContentDescription("Internal storage root").assertIsDisplayed()
  }

  @Test
  fun filesContent_badgeClickDoesNotOpenFileAndActionSheetShowsInsightRow() {
    val badgeClicks = mutableListOf<FileEntryItem>()
    val fileClicks = mutableListOf<FileEntryItem>()
    val insightRowClicks = mutableListOf<FileEntryItem>()

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = sampleFilesUiState(viewMode = FilesViewMode.LIST),
        onFileClick = { fileClicks.add(it) },
        onBadgeClick = { badgeClicks.add(it) },
        onSheetInsightClick = { insightRowClicks.add(it) },
      )
    }

    composeTestRule.onNodeWithText("Due in 12d").performClick()
    assertThat(badgeClicks.map { it.name }).containsExactly("Lease_2027_Final.pdf")
    assertThat(fileClicks).isEmpty()

    composeTestRule.onNodeWithText("Duplicate").performClick()
    assertThat(badgeClicks.map { it.name }).containsExactly("Lease_2027_Final.pdf", "StateFarm_Policy_2026.pdf")
    assertThat(fileClicks).isEmpty()

    composeTestRule.onNodeWithContentDescription("More actions for StateFarm_Policy_2026.pdf").performClick()
    composeTestRule.onNodeWithText("Review duplicate").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    assertThat(insightRowClicks.map { it.name }).containsExactly("StateFarm_Policy_2026.pdf")
  }

  @Test
  fun fileInsightSheets_dispatchIgnoreAndReviewCallbacks() {
    var deadlineIgnored = 0
    var duplicateIgnored = 0
    var reviewClicked = 0
    val deadlineSheet = ActiveFileInsightSheet.Deadline(
      insightId = dev.bongballe.libs.model.InsightId("deadline:lease"),
      title = "Sign apartment lease",
      dueDateIso = "2027-01-01",
      monthShort = "JAN",
      dayOfMonth = "1",
      relativeDuePhrase = "In 12 days",
      documentId = DocumentId("Download/Lease_2027_Final.pdf"),
      sourceFileName = "Lease_2027_Final.pdf",
      sourceType = DocumentType.PDF,
      contextSnippet = "Sign before Jan 1.",
    )
    composeTestRule.setContentWithTheme {
      androidx.compose.foundation.layout.Column {
        FileDeadlineInsightSheetContent(
          sheet = deadlineSheet,
          onOpenFile = {},
          onAddToCalendar = {},
          onIgnore = { deadlineIgnored++ },
        )
        FileDuplicateInsightSheetContent(
          sheet = FileInsightSheetScreenshotTest.sampleDuplicateSheet(allSelected = true),
          onToggleMember = {},
          onOpenMember = {},
          onIgnore = { duplicateIgnored++ },
          onMoveSelectedToTrash = {},
          onOpenReviewAndClean = { reviewClicked++ },
        )
      }
    }

    composeTestRule.onNodeWithText("Open Review & clean").performClick()
    assertThat(reviewClicked).isEqualTo(1)

    val ignoreNodes = composeTestRule.onAllNodes(hasText("Ignore"))
    ignoreNodes[0].performClick()
    ignoreNodes[1].performClick()
    assertThat(deadlineIgnored).isEqualTo(1)
    assertThat(duplicateIgnored).isEqualTo(1)
  }

  @Test
  fun filesContent_gridBadgeClickAndSelectionModeSuppressesBadgeClicks() {
    val badgeClicks = mutableListOf<FileEntryItem>()
    val fileClicks = mutableListOf<FileEntryItem>()

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        onFileClick = { fileClicks.add(it) },
        onBadgeClick = { badgeClicks.add(it) },
      )
    }

    composeTestRule.onNodeWithContentDescription("Switch to list view").assertIsDisplayed()
    composeTestRule.onNodeWithText("Duplicate")
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
      .performClick()
    assertThat(badgeClicks.map { it.name }).containsExactly("StateFarm_Policy_2026.pdf")
    assertThat(fileClicks).isEmpty()

    // Enter selection mode in grid view; badge tap should select/toggle rather than invoke onBadgeClick.
    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("Duplicate").performClick()
    assertThat(badgeClicks).hasSize(1)
    assertThat(fileClicks.map { it.name }).contains("StateFarm_Policy_2026.pdf")

    // Clear selection to reveal view-mode toggle, switch to list view, then re-enter selection mode.
    composeTestRule.onNodeWithContentDescription("Clear selection").performClick()
    composeTestRule.onNodeWithContentDescription("Switch to list view").performClick()
    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("Due in 12d").assertDoesNotExist()
    assertThat(badgeClicks).hasSize(1)
    assertThat(fileClicks.map { it.name }).containsExactly("StateFarm_Policy_2026.pdf")
  }

  @Test
  fun filesContent_duplicateSheetOpenReviewAndCleanDismissesSheetAndPassesFocusId() {
    val focusIds = mutableListOf<String?>()
    val duplicateSheet = FileInsightSheetScreenshotTest.sampleDuplicateSheet(allSelected = false)
    val initialState = sampleFilesUiState().copy(activeInsightSheet = duplicateSheet)

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = initialState,
        onReviewReclaimable = { focusIds.add(it) },
      )
    }

    composeTestRule.onNodeWithText("Open Review & clean").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()

    assertThat(focusIds).containsExactly(duplicateSheet.insightId.value)
    composeTestRule.onNodeWithText("Open Review & clean").assertDoesNotExist()
  }

  @Test
  fun filesContent_duplicateSheetImageViewerSyncsBackToSheet() {
    val imgKeepId = DocumentId("Documents/photo_keep.jpg")
    val imgCopyId = DocumentId("WhatsApp/photo_copy.jpg")
    val dupSheet = ActiveFileInsightSheet.Duplicate(
      insightId = InsightId("dup:images"),
      kind = DuplicateKind.NEAR,
      title = "Similar files · 2 files",
      rationale = "Visually similar photos",
      members = listOf(
        DuplicateSheetMember(
          documentId = imgKeepId,
          displayName = "photo_keep.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 2_000_000L,
          sourceLabel = "Documents",
          isSelectedForTrash = false,
          isSuggestedKeep = true,
        ),
        DuplicateSheetMember(
          documentId = imgCopyId,
          displayName = "photo_copy.jpg",
          type = DocumentType.IMAGE,
          sizeBytes = 1_500_000L,
          sourceLabel = "WhatsApp",
          isSelectedForTrash = true,
          isSuggestedKeep = false,
        ),
      ),
    )
    var state by mutableStateOf(sampleFilesUiState().copy(activeInsightSheet = dupSheet))

    composeTestRule.setContentWithTheme {
      FilesContent(
        state = state,
        contentPadding = PaddingValues(0.dp),
        snackbarHostState = remember { SnackbarHostState() },
        onOpenSettings = {},
        onLensSelect = {},
        onToggleViewMode = {},
        onSortSelect = {},
        onBreadcrumbClick = {},
        onNavigateUp = {},
        onFolderClick = {},
        onFileClick = {},
        onItemLongClick = {},
        onMoreClick = {},
        onClearSelection = {},
        onToggleSelectAll = {},
        onBatchShare = {},
        onBatchMove = {},
        onBatchCopy = {},
        onBatchTrash = {},
        onTypeSelect = {},
        onReviewReclaimable = {},
        onDossierClick = {},
        onDossierBack = {},
        onDossierTogglePin = {},
        onDossierRenameClick = {},
        onDossierFilterSelect = {},
        onDossierAddToCalendar = {},
        onAskAboutDossier = {},
        onEmptyTrashRequest = {},
        onRestoreTrash = {},
        onDismissActionSheet = {},
        onSheetShareClean = {},
        onSheetShare = {},
        onSheetRename = {},
        onSheetMove = {},
        onSheetCopy = {},
        onSheetAddToDossier = {},
        onSheetRemoveFromDossier = {},
        onSheetDetails = {},
        onSheetTrash = {},
        onDismissInsightSheet = { state = state.copy(activeInsightSheet = null, imageViewer = null) },
        onInsightOpenDocument = { docId ->
          state = state.copy(
            imageViewer = FilesImageViewerState.DuplicateSheet(dupSheet.insightId, docId.relativePath),
          )
        },
        onInsightToggleDuplicateMember = { docId ->
          val current = state.activeInsightSheet as ActiveFileInsightSheet.Duplicate
          state = state.copy(
            activeInsightSheet = current.copy(
              members = current.members.map { member ->
                if (member.documentId == docId) {
                  member.copy(isSelectedForTrash = !member.isSelectedForTrash)
                } else {
                  member
                }
              },
            ),
          )
        },
        onDismissImageViewer = { state = state.copy(imageViewer = null) },
        onRenameConfirm = { _, _ -> },
        onRenameDismiss = {},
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
        onEmptyTrashConfirm = {},
        onEmptyTrashDismiss = {},
      )
    }

    composeTestRule.onNodeWithContentDescription("Open photo_keep.jpg").performClick()
    composeTestRule.waitForIdle()

    // Pager opens cleanly above the modal bottom sheet.
    composeTestRule.onNodeWithText("1 of 2", substring = true).assertIsDisplayed()
    composeTestRule.onNode(hasText("Keep") and isToggleable()).assertIsOff().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNode(hasText("Selected for Trash") and isToggleable()).assertIsOn()
    composeTestRule.onAllNodesWithText("All copies will move to Trash").assertCountEquals(2)

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("2 of 2", substring = true).assertIsDisplayed()
    composeTestRule.onNode(hasText("Selected for Trash") and isToggleable()).assertIsOn()

    composeTestRule.onNodeWithContentDescription("Close").performClick()
    composeTestRule.waitForIdle()

    // Underlying duplicate sheet stays open and reflects the synced selection.
    composeTestRule.onNodeWithText("Open Review & clean").assertIsDisplayed()
    composeTestRule.onNodeWithText("All copies will move to Trash").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move all 2 copies to Trash", substring = true).assertIsDisplayed()
  }

  @Test
  fun filesContent_folderImageOpensPagerAndSwipesBetweenImages() {
    val img1 = FileEntryItem(
      file = File("/storage/emulated/0/Pictures/One.jpg"),
      documentId = DocumentId("Pictures/One.jpg"),
      name = "One.jpg",
      isDirectory = false,
      documentType = DocumentType.IMAGE,
      sizeBytes = 1_000_000L,
      childCount = null,
      lastModifiedEpochMillis = 1_767_000_000_000L,
      parentLabel = "Pictures",
      relativePath = "Pictures/One.jpg",
    )
    val doc = FileEntryItem(
      file = File("/storage/emulated/0/Pictures/Notes.pdf"),
      documentId = DocumentId("Pictures/Notes.pdf"),
      name = "Notes.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 500_000L,
      childCount = null,
      lastModifiedEpochMillis = 1_767_000_000_000L,
      parentLabel = "Pictures",
      relativePath = "Pictures/Notes.pdf",
    )
    val img2 = FileEntryItem(
      file = File("/storage/emulated/0/Pictures/Two.png"),
      documentId = DocumentId("Pictures/Two.png"),
      name = "Two.png",
      isDirectory = false,
      documentType = DocumentType.IMAGE,
      sizeBytes = 2_000_000L,
      childCount = null,
      lastModifiedEpochMillis = 1_767_000_000_000L,
      parentLabel = "Pictures",
      relativePath = "Pictures/Two.png",
    )
    var state by mutableStateOf(
      sampleFilesUiState().copy(
        folders = emptyList(),
        files = listOf(img1, doc, img2),
      ),
    )

    composeTestRule.setContentWithTheme {
      FilesContent(
        state = state,
        contentPadding = PaddingValues(0.dp),
        snackbarHostState = remember { SnackbarHostState() },
        onOpenSettings = {},
        onLensSelect = {},
        onToggleViewMode = {},
        onSortSelect = {},
        onBreadcrumbClick = {},
        onNavigateUp = {},
        onFolderClick = {},
        onFileClick = { file ->
          val images = state.files
            .filter { FileVisualKind.isInlineImage(it.name, it.documentType) }
            .map {
              SfmImageViewerItem(
                key = it.relativePath,
                file = null,
                displayName = it.name,
                subtitle = formatByteSize(it.sizeBytes ?: 0L),
              )
            }
          state = state.copy(imageViewer = FilesImageViewerState.Collection(images, file.relativePath))
        },
        onItemLongClick = {},
        onMoreClick = {},
        onClearSelection = {},
        onToggleSelectAll = {},
        onBatchShare = {},
        onBatchMove = {},
        onBatchCopy = {},
        onBatchTrash = {},
        onTypeSelect = {},
        onReviewReclaimable = {},
        onDossierClick = {},
        onDossierBack = {},
        onDossierTogglePin = {},
        onDossierRenameClick = {},
        onDossierFilterSelect = {},
        onDossierAddToCalendar = {},
        onAskAboutDossier = {},
        onEmptyTrashRequest = {},
        onRestoreTrash = {},
        onDismissActionSheet = {},
        onSheetShareClean = {},
        onSheetShare = {},
        onSheetRename = {},
        onSheetMove = {},
        onSheetCopy = {},
        onSheetAddToDossier = {},
        onSheetRemoveFromDossier = {},
        onSheetDetails = {},
        onSheetTrash = {},
        onDismissImageViewer = { state = state.copy(imageViewer = null) },
        onRenameConfirm = { _, _ -> },
        onRenameDismiss = {},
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
        onEmptyTrashConfirm = {},
        onEmptyTrashDismiss = {},
      )
    }

    composeTestRule.onNodeWithText("One.jpg").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("1 of 2", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("Keep").assertDoesNotExist()
    composeTestRule.onNodeWithText("Selected for Trash").assertDoesNotExist()

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onAllNodesWithText("Two.png").assertCountEquals(2)
    composeTestRule.onNodeWithText("2 of 2", substring = true).assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Close").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Notes.pdf").assertIsDisplayed()
  }

  @Test
  fun fileInsightSheets_largeDuplicateGroupScrollsToBottomActions() {
    var reviewClicks = 0
    val members = (1..8).map { index ->
      DuplicateSheetMember(
        documentId = DocumentId("Documents/Folder$index/Policy_$index.pdf"),
        displayName = "Policy_$index.pdf",
        type = DocumentType.PDF,
        sizeBytes = 2_000_000L,
        sourceLabel = "Documents/Folder$index",
        isSelectedForTrash = index > 1,
        isSuggestedKeep = index == 1,
      )
    }
    val largeSheet = ActiveFileInsightSheet.Duplicate(
      insightId = dev.bongballe.libs.model.InsightId("dup:large"),
      kind = dev.bongballe.libs.model.DuplicateKind.EXACT,
      title = "Exact duplicate · 8 files",
      rationale = "Identical file in 8 folders",
      members = members,
    )

    composeTestRule.setContentWithTheme {
      Box(modifier = Modifier.height(420.dp)) {
        FileDuplicateInsightSheetContent(
          sheet = largeSheet,
          onToggleMember = {},
          onOpenMember = {},
          onIgnore = {},
          onMoveSelectedToTrash = {},
          onOpenReviewAndClean = { reviewClicks++ },
        )
      }
    }

    composeTestRule.onNodeWithText("Open Review & clean")
      .performScrollTo()
      .assertIsDisplayed()
      .performClick()
    assertThat(reviewClicks).isEqualTo(1)
  }

  @OptIn(DelicateCoilApi::class)
  @Test
  fun filesContent_foldersGridDeletePreservesLoadedImagesWithoutReloadOrAlphaBlink() {
    val tempDir = Files.createTempDirectory("sfm_grid_delete_flicker").toFile()
    val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
    val imageLoader = createCountingImageLoader(requestCounts)
    SingletonImageLoader.setUnsafe(imageLoader)
    try {
      val imageItems = (1..6).map { index -> createSolidRedPngItem(tempDir, "Photo_$index.png") }
      val state = sampleFilesUiState(
        activeLens = FilesLens.FOLDERS,
        viewMode = FilesViewMode.GRID,
      ).copy(
        folders = emptyList(),
        files = imageItems,
      )

      composeTestRule.setContent {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surface) {
            TestFilesHost(initialState = state, applyTrashToState = true)
          }
        }
      }

      val allNames = imageItems.map { it.name }
      waitForLoadedImages(allNames, requestCounts)

      val breadcrumbTopBefore = composeTestRule.onNodeWithContentDescription(
        "Internal storage root",
      ).getBoundsInRoot().top
      composeTestRule.onNodeWithContentDescription("Photo_1.png").performTouchInput { longClick() }
      composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
      val breadcrumbTopSelected = composeTestRule.onNodeWithContentDescription("Internal storage root")
        .getBoundsInRoot().top
      assertThat(breadcrumbTopSelected).isEqualTo(breadcrumbTopBefore)

      val survivors = allNames.drop(1)
      composeTestRule.mainClock.autoAdvance = false
      try {
        composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()

        val pixelCheckFrames = setOf(0, 1, 2, 3, 5, 10, 24)
        for (frame in 0..24) {
          if (frame > 0) {
            composeTestRule.mainClock.advanceTimeBy(16L)
          }
          val breadcrumbTopFrame = composeTestRule.onNodeWithContentDescription("Internal storage root")
            .getBoundsInRoot().top
          assertThat(breadcrumbTopFrame).isEqualTo(breadcrumbTopBefore)
          for (name in survivors) {
            composeTestRule.onAllNodesWithText(name).assertCountEquals(0)
            composeTestRule.onNodeWithContentDescription(name).assertExists()
          }
          if (frame in pixelCheckFrames) {
            assertOpaqueRedLowerCenter("Photo_2.png", frame)
            assertOpaqueRedLowerCenter("Photo_6.png", frame)
          }
        }
      } finally {
        composeTestRule.mainClock.autoAdvance = true
      }

      composeTestRule.waitForIdle()
      assertThat(
        composeTestRule.onAllNodesWithContentDescription("Photo_1.png").fetchSemanticsNodes(),
      ).isEmpty()

      val b2 = composeTestRule.onNodeWithContentDescription("Photo_2.png").getBoundsInRoot()
      val b3 = composeTestRule.onNodeWithContentDescription("Photo_3.png").getBoundsInRoot()
      val b4 = composeTestRule.onNodeWithContentDescription("Photo_4.png").getBoundsInRoot()
      val b5 = composeTestRule.onNodeWithContentDescription("Photo_5.png").getBoundsInRoot()
      val b6 = composeTestRule.onNodeWithContentDescription("Photo_6.png").getBoundsInRoot()
      assertThat(b3.top).isEqualTo(b2.top)
      assertThat(b4.top).isEqualTo(b2.top)
      assertThat(b3.left.value).isGreaterThan(b2.left.value)
      assertThat(b4.left.value).isGreaterThan(b3.left.value)
      assertThat(b6.top).isEqualTo(b5.top)
      assertThat(b5.top.value).isGreaterThan(b2.top.value)
      assertThat(b6.left.value).isGreaterThan(b5.left.value)

      for (name in survivors) {
        assertThat(requestCounts[name]?.get()).isEqualTo(1)
      }
    } finally {
      SingletonImageLoader.reset()
      imageLoader.shutdown()
      tempDir.deleteRecursively()
    }
  }

  @OptIn(DelicateCoilApi::class)
  @Test
  fun filesContent_typesGridDeletePreservesSurvivingImagesAndHeaderCollapsesOnScroll() {
    val tempDir = Files.createTempDirectory("sfm_types_grid_delete").toFile()
    val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
    val imageLoader = createCountingImageLoader(requestCounts)
    SingletonImageLoader.setUnsafe(imageLoader)
    try {
      val imageItems = (1..6).map { index -> createSolidRedPngItem(tempDir, "Photo_$index.png") }
      val manyDocs = (1..21).map { index ->
        FileEntryItem(
          file = File("/storage/emulated/0/Doc_$index.pdf"),
          documentId = DocumentId("Doc_$index.pdf"),
          name = "Doc_$index.pdf",
          isDirectory = false,
          documentType = DocumentType.PDF,
          sizeBytes = index * 100_000L,
          childCount = null,
          lastModifiedEpochMillis = TEST_NOW_MILLIS,
          parentLabel = "Internal storage",
          relativePath = "Doc_$index.pdf",
        )
      }
      val state = sampleFilesUiState(
        activeLens = FilesLens.TYPES,
        viewMode = FilesViewMode.GRID,
        isAtStorageRoot = true,
      ).copy(
        folders = emptyList(),
        files = manyDocs,
        selectedType = FileTypeCategory.IMAGES,
        typeFiles = imageItems,
      )

      composeTestRule.setContent {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surface) {
            TestFilesHost(initialState = state, applyTrashToState = true)
          }
        }
      }

      val allNames = imageItems.map { it.name }
      waitForLoadedImages(allNames, requestCounts)

      val drilldownTopBefore = composeTestRule.onNodeWithContentDescription("Back to All types").getBoundsInRoot().top
      composeTestRule.onNodeWithContentDescription("Photo_1.png").performTouchInput { longClick() }
      composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
      val drilldownTopSelected = composeTestRule.onNodeWithContentDescription("Back to All types")
        .getBoundsInRoot().top
      assertThat(drilldownTopSelected).isEqualTo(drilldownTopBefore)
      val survivors = allNames.drop(1)
      composeTestRule.mainClock.autoAdvance = false
      try {
        composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()

        for (frame in 0..10) {
          if (frame > 0) {
            composeTestRule.mainClock.advanceTimeBy(16L)
          }
          val drilldownTopFrame = composeTestRule.onNodeWithContentDescription("Back to All types")
            .getBoundsInRoot().top
          assertThat(drilldownTopFrame).isEqualTo(drilldownTopBefore)
          for (name in survivors) {
            composeTestRule.onAllNodesWithText(name).assertCountEquals(0)
            composeTestRule.onNodeWithContentDescription(name).assertExists()
          }
        }
      } finally {
        composeTestRule.mainClock.autoAdvance = true
      }
      composeTestRule.waitForIdle()

      assertThat(
        composeTestRule.onAllNodesWithContentDescription("Photo_1.png").fetchSemanticsNodes(),
      ).isEmpty()
      for (name in survivors) {
        composeTestRule.onAllNodesWithText(name).assertCountEquals(0)
        composeTestRule.onNodeWithContentDescription(name).assertIsDisplayed()
        assertThat(requestCounts[name]?.get()).isEqualTo(1)
      }

      composeTestRule.onNodeWithText("Folders").performClick()
      composeTestRule.waitForIdle()

      val homeBefore = composeTestRule.onNodeWithContentDescription("Internal storage root").getBoundsInRoot()
      composeTestRule.onNode(
        hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
      ).performTouchInput { swipeUp() }
      composeTestRule.waitForIdle()

      val homeAfter = composeTestRule.onNodeWithContentDescription("Internal storage root").getBoundsInRoot()
      assertThat(homeAfter.top.value).isLessThan(homeBefore.top.value)
      composeTestRule.onNodeWithContentDescription("Internal storage root").assertIsDisplayed()
    } finally {
      SingletonImageLoader.reset()
      imageLoader.shutdown()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun filesContent_coldStartBreadcrumbsDoNotSlideAndDrilldownPreservesOutgoingSnapshot() {
    val root = File("/storage/emulated/0")
    val taxDir = File(root, "Tax Returns")
    val rootFile = FileEntryItem(
      file = File(root, "RootContract.pdf"),
      documentId = DocumentId("RootContract.pdf"),
      name = "RootContract.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 512_000L,
      childCount = null,
      lastModifiedEpochMillis = TEST_NOW_MILLIS,
      parentLabel = "Internal storage",
      relativePath = "RootContract.pdf",
    )
    val childFile = FileEntryItem(
      file = File(taxDir, "Return_2026.pdf"),
      documentId = DocumentId("Tax Returns/Return_2026.pdf"),
      name = "Return_2026.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 1_024_000L,
      childCount = null,
      lastModifiedEpochMillis = TEST_NOW_MILLIS,
      parentLabel = "Tax Returns",
      relativePath = "Tax Returns/Return_2026.pdf",
    )
    val stateHolder = TestFilesStateHolder(
      sampleFilesUiState(
        isAtStorageRoot = true,
        currentDirectory = root,
        breadcrumbs = emptyList(),
      ).copy(
        folders = listOf(sampleFolders().first()),
        files = listOf(rootFile),
      ),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(stateOverride = stateHolder)
    }

    val rootBoundsBefore = composeTestRule.onNodeWithText("RootContract.pdf").getBoundsInRoot()

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.runOnUiThread {
        stateHolder.value = stateHolder.value.copy(
          breadcrumbs = listOf(BreadcrumbSegment("Internal storage", root)),
        )
        Snapshot.sendApplyNotifications()
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      for (frame in 0..8) {
        if (frame > 0) {
          composeTestRule.mainClock.advanceTimeBy(16L)
        }
        composeTestRule.onAllNodesWithText("RootContract.pdf").assertCountEquals(1)
        val bounds = composeTestRule.onNodeWithText("RootContract.pdf").getBoundsInRoot()
        assertWithMessage("RootContract.pdf left at frame $frame")
          .that(bounds.left)
          .isEqualTo(rootBoundsBefore.left)
      }
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
    composeTestRule.waitForIdle()

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.runOnUiThread {
        stateHolder.value = stateHolder.value.copy(
          isAtStorageRoot = false,
          currentDirectory = taxDir,
          breadcrumbs = listOf(
            BreadcrumbSegment("Internal storage", root),
            BreadcrumbSegment("Tax Returns", taxDir),
          ),
          folders = emptyList(),
          files = listOf(childFile),
        )
        Snapshot.sendApplyNotifications()
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(16L)
      composeTestRule.onAllNodesWithText("RootContract.pdf").assertCountEquals(1)
      composeTestRule.onAllNodesWithText("Return_2026.pdf").assertCountEquals(1)
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("Return_2026.pdf").assertIsDisplayed()
    composeTestRule.onNodeWithText("RootContract.pdf").assertDoesNotExist()
  }

  @Test
  fun filesContent_dossierInPlaceMutationDoesNotReenterAndBackPreservesOutgoingSnapshot() {
    val leaseFile = FileEntryItem(
      file = File("/storage/emulated/0/Download/Lease_2027.pdf"),
      documentId = DocumentId("Download/Lease_2027.pdf"),
      name = "Lease_2027.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 2_000_000L,
      childCount = null,
      lastModifiedEpochMillis = TEST_NOW_MILLIS,
      parentLabel = "Download",
      relativePath = "Download/Lease_2027.pdf",
    )
    val depositFile = FileEntryItem(
      file = File("/storage/emulated/0/Download/Deposit_Receipt.pdf"),
      documentId = DocumentId("Download/Deposit_Receipt.pdf"),
      name = "Deposit_Receipt.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 400_000L,
      childCount = null,
      lastModifiedEpochMillis = TEST_NOW_MILLIS,
      parentLabel = "Download",
      relativePath = "Download/Deposit_Receipt.pdf",
    )
    val taxFile = FileEntryItem(
      file = File("/storage/emulated/0/Download/Return_2026.pdf"),
      documentId = DocumentId("Download/Return_2026.pdf"),
      name = "Return_2026.pdf",
      isDirectory = false,
      documentType = DocumentType.PDF,
      sizeBytes = 800_000L,
      childCount = null,
      lastModifiedEpochMillis = TEST_NOW_MILLIS,
      parentLabel = "Download",
      relativePath = "Download/Return_2026.pdf",
    )
    val apartment = DossierCardUiModel(
      id = "dos-apt",
      name = "Apartment",
      isPinned = true,
      fileCount = 2,
      folderCount = 1,
      sourceLabels = listOf("Download"),
      deadline = null,
      files = listOf(leaseFile, depositFile),
    )
    val taxes = DossierCardUiModel(
      id = "dos-tax",
      name = "2026 Taxes",
      isPinned = false,
      fileCount = 1,
      folderCount = 1,
      sourceLabels = listOf("Download"),
      deadline = null,
      files = listOf(taxFile),
    )
    val stateHolder = TestFilesStateHolder(
      sampleFilesUiState(
        activeLens = FilesLens.DOSSIERS,
        activeDossierId = apartment.id,
      ).copy(dossiers = listOf(apartment, taxes)),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(stateOverride = stateHolder)
    }

    composeTestRule.onNodeWithText("Lease_2027.pdf").assertIsDisplayed()
    composeTestRule.onNodeWithText("Deposit_Receipt.pdf").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Unpin collection").assertIsDisplayed()

    composeTestRule.mainClock.autoAdvance = false
    try {
      val updatedApartment = apartment.copy(
        name = "Apartment 2027",
        isPinned = false,
        fileCount = 1,
        files = listOf(leaseFile),
      )
      composeTestRule.runOnUiThread {
        stateHolder.value = stateHolder.value.copy(
          dossiers = listOf(updatedApartment, taxes),
        )
        Snapshot.sendApplyNotifications()
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      for (frame in 0..8) {
        if (frame > 0) {
          composeTestRule.mainClock.advanceTimeBy(16L)
        }
        composeTestRule.onAllNodesWithText("Lease_2027.pdf").assertCountEquals(1)
        composeTestRule.onAllNodesWithText("Apartment 2027").assertCountEquals(1)
        composeTestRule.onAllNodesWithText("Apartment").assertCountEquals(0)
        composeTestRule.onAllNodesWithText("Deposit_Receipt.pdf").assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription("Pin collection").assertCountEquals(1)
      }
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
    composeTestRule.waitForIdle()

    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.runOnUiThread {
        stateHolder.value = stateHolder.value.copy(activeDossierId = null)
        Snapshot.sendApplyNotifications()
      }
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.mainClock.advanceTimeBy(16L)
      composeTestRule.onAllNodesWithContentDescription("Back to collections").assertCountEquals(1)
      composeTestRule.onAllNodesWithText("Lease_2027.pdf").assertCountEquals(1)
      composeTestRule.onAllNodesWithText("2026 Taxes").assertCountEquals(1)
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithContentDescription("Back to collections").assertDoesNotExist()
    composeTestRule.onNodeWithText("2026 Taxes").assertIsDisplayed()
  }

  @Test
  fun filesContent_multiSelectListThumbnailsOpenFileWithoutTogglingSelection() {
    val fileClicks = mutableListOf<String>()
    val openedFiles = mutableListOf<String>()

    composeTestRule.setContentWithTheme {
      TestFilesHost(
        initialState = sampleFilesUiState(viewMode = FilesViewMode.LIST),
        onFileClick = { fileClicks.add(it.name) },
        onOpenFile = { openedFiles.add(it.name) },
      )
    }

    // Outside selection mode, thumbnail has no separate Open node so row tap handles opening.
    composeTestRule.onNodeWithContentDescription("Open PayStub_Dec2026.pdf").assertDoesNotExist()

    // Enter multi-select mode in Folders list.
    composeTestRule.onNodeWithText("Lease_2027_Final.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()

    // Tapping a thumbnail opens that file without changing selection.
    composeTestRule.onNodeWithContentDescription("Open PayStub_Dec2026.pdf").performClick()
    assertThat(openedFiles).containsExactly("PayStub_Dec2026.pdf")
    assertThat(fileClicks).isEmpty()
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()

    // Tapping the filename toggles selection without opening the file.
    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performClick()
    assertThat(fileClicks).containsExactly("PayStub_Dec2026.pdf")
    assertThat(openedFiles).containsExactly("PayStub_Dec2026.pdf")
    composeTestRule.onNodeWithText("2 selected").assertIsDisplayed()

    // Verify Collection detail list multi-select behaves identically.
    composeTestRule.onNodeWithContentDescription("Clear selection").performClick()
    composeTestRule.onNodeWithText("Collections").performClick()
    composeTestRule.onNodeWithText("Apartment").performClick()
    composeTestRule.onNodeWithText("Lease_2027_Final.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Open StateFarm_Policy_2026.pdf").performClick()
    assertThat(openedFiles).containsExactly("PayStub_Dec2026.pdf", "StateFarm_Policy_2026.pdf")
    assertThat(fileClicks).containsExactly("PayStub_Dec2026.pdf")
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
  }

  @Test
  fun fileDuplicateInsightSheet_thumbnailOpensMemberWithoutTogglingSelection() {
    val openedIds = mutableListOf<DocumentId>()
    val toggledIds = mutableListOf<DocumentId>()
    val sheet = FileInsightSheetScreenshotTest.sampleDuplicateSheet(allSelected = false)

    composeTestRule.setContentWithTheme {
      FileDuplicateInsightSheetContent(
        sheet = sheet,
        onToggleMember = { toggledIds.add(it) },
        onOpenMember = { openedIds.add(it) },
        onIgnore = {},
        onMoveSelectedToTrash = {},
        onOpenReviewAndClean = {},
      )
    }

    composeTestRule.onAllNodesWithContentDescription("Open StateFarm_Policy_2026.pdf")[0].performClick()
    assertThat(openedIds).containsExactly(sheet.members[0].documentId)
    assertThat(toggledIds).isEmpty()

    composeTestRule.onAllNodesWithText("StateFarm_Policy_2026.pdf")[0].performClick()
    assertThat(toggledIds).containsExactly(sheet.members[0].documentId)
    assertThat(openedIds).containsExactly(sheet.members[0].documentId)
  }

  private fun createCountingImageLoader(
    requestCounts: ConcurrentHashMap<String, AtomicInteger>,
  ): ImageLoader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
    .diskCache { null }
    .eventListener(
      object : EventListener() {
        override fun onStart(request: ImageRequest) {
          val preview = request.data as? FilePreviewRequest ?: return
          requestCounts.computeIfAbsent(preview.file.name) { AtomicInteger(0) }.incrementAndGet()
        }
      },
    )
    .components {
      add(FilePreviewKeyer())
      add(FileThumbnailFetcher.Factory(Dispatchers.IO))
    }
    .build()

  private fun createSolidRedPngItem(tempDir: File, fileName: String): FileEntryItem {
    val pngFile = File(tempDir, fileName)
    val bitmap = createBitmap(64, 64)
    bitmap.eraseColor(Color.RED)
    pngFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    bitmap.recycle()
    return FileEntryItem(
      file = pngFile,
      documentId = DocumentId("Download/$fileName"),
      name = fileName,
      isDirectory = false,
      documentType = DocumentType.IMAGE,
      sizeBytes = pngFile.length(),
      childCount = null,
      lastModifiedEpochMillis = TEST_NOW_MILLIS,
      parentLabel = "Download",
      relativePath = "Download/$fileName",
    )
  }

  private fun waitForLoadedImages(
    names: List<String>,
    requestCounts: ConcurrentHashMap<String, AtomicInteger>,
  ) {
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      names.all { name ->
        composeTestRule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()
      }
    }
    for (name in names) {
      composeTestRule.onAllNodesWithText(name).assertCountEquals(0)
      assertThat(requestCounts[name]?.get()).isEqualTo(1)
    }
  }

  private fun assertOpaqueRedLowerCenter(contentDescription: String, frame: Int) {
    val pixelMap = composeTestRule.onNodeWithContentDescription(contentDescription)
      .captureToImage()
      .toPixelMap()
    val x = pixelMap.width / 2
    val y = (pixelMap.height * 0.7f).toInt().coerceIn(0, pixelMap.height - 1)
    val pixel = pixelMap[x, y]
    assertThat(pixel.alpha).isGreaterThan(0.95f)
    assertThat(pixel.red).isGreaterThan(0.9f)
    assertWithMessage("$contentDescription green at frame $frame")
      .that(pixel.green)
      .isLessThan(0.1f)
    assertWithMessage("$contentDescription blue at frame $frame")
      .that(pixel.blue)
      .isLessThan(0.1f)
  }

  private class TestFilesStateHolder(initialState: FilesUiState) {
    val backing = mutableStateOf(initialState)
    var value: FilesUiState by backing
  }

  @Composable
  private fun TestFilesHost(
    initialState: FilesUiState = sampleFilesUiState(),
    stateOverride: TestFilesStateHolder? = null,
    applyTrashToState: Boolean = false,
    onNavigateUp: () -> Unit = {},
    onBreadcrumbClick: (File) -> Unit = {},
    onTrash: (FileEntryItem) -> Unit = {},
    onRename: (String) -> Unit = {},
    onEmptyTrash: () -> Unit = {},
    onBatchShare: () -> Unit = {},
    onBatchTrash: () -> Unit = {},
    onPinToggle: () -> Unit = {},
    onAskDossier: () -> Unit = {},
    onDeleteDossierConfirm: (String) -> Unit = {},
    onSortSelect: (FilesSortOrder) -> Unit = {},
    onFileClick: (FileEntryItem) -> Unit = {},
    onOpenFile: (FileEntryItem) -> Unit = {},
    onBadgeClick: (FileEntryItem) -> Unit = {},
    onSheetInsightClick: (FileEntryItem) -> Unit = {},
    onReviewReclaimable: (String?) -> Unit = {},
    onMergeConfirm: (List<String>, String) -> Unit = { _, _ -> },
  ) {
    val internalHolder = remember { TestFilesStateHolder(initialState) }
    var state by (stateOverride ?: internalHolder).backing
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
      onSortSelect = { order ->
        onSortSelect(order)
        state = state.copy(sortOrder = order)
      },
      onBreadcrumbClick = onBreadcrumbClick,
      onNavigateUp = onNavigateUp,
      onFolderClick = { folder ->
        if (state.isSelectionMode) {
          val next = if (folder.relativePath in state.selectedPaths) {
            state.selectedPaths - folder.relativePath
          } else {
            state.selectedPaths + folder.relativePath
          }
          state = state.copy(selectedPaths = next)
        }
      },
      onFileClick = { file ->
        onFileClick(file)
        if (state.isSelectionMode) {
          val next = if (file.relativePath in state.selectedPaths) {
            state.selectedPaths - file.relativePath
          } else {
            state.selectedPaths + file.relativePath
          }
          state = state.copy(selectedPaths = next)
        }
      },
      onOpenFile = onOpenFile,
      onItemLongClick = { item -> state = state.copy(selectedPaths = setOf(item.relativePath)) },
      onMoreClick = { item -> state = state.copy(actionSheetItem = item, selectedPaths = emptySet()) },
      onBadgeClick = onBadgeClick,
      onDismissInsightSheet = { state = state.copy(activeInsightSheet = null) },
      onClearSelection = { state = state.copy(selectedPaths = emptySet()) },
      onToggleSelectAll = {
        val all = state.visibleSelectableItems.map { it.relativePath }.toSet()
        state = state.copy(selectedPaths = if (state.selectedPaths.containsAll(all)) emptySet() else all)
      },
      onBatchShare = onBatchShare,
      onBatchMove = {},
      onBatchCopy = {},
      onBatchTrash = {
        if (applyTrashToState) {
          val removed = state.selectedPaths
          state = state.copy(
            folders = state.folders.filterNot { it.relativePath in removed },
            files = state.files.filterNot { it.relativePath in removed },
            typeFiles = state.typeFiles.filterNot { it.relativePath in removed },
            selectedPaths = emptySet(),
          )
        }
        onBatchTrash()
      },
      onTypeSelect = {},
      onReviewReclaimable = onReviewReclaimable,
      onDossierClick = { dossier -> state = state.copy(activeDossierId = dossier.id) },
      onDossierBack = { state = state.copy(activeDossierId = null) },
      onDossierTogglePin = onPinToggle,
      onDossierRenameClick = {},
      onDossierDeleteClick = {
        state = state.copy(deleteDossierTarget = state.activeDossier)
      },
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
      onSheetDetails = { item -> state = state.copy(actionSheetItem = null, detailsTarget = item) },
      onSheetTrash = { item ->
        onTrash(item)
        state = if (applyTrashToState) {
          state.copy(
            folders = state.folders.filterNot { it.relativePath == item.relativePath },
            files = state.files.filterNot { it.relativePath == item.relativePath },
            typeFiles = state.typeFiles.filterNot { it.relativePath == item.relativePath },
            actionSheetItem = null,
          )
        } else {
          state.copy(actionSheetItem = null)
        }
      },
      onSheetInsightClick = { item ->
        onSheetInsightClick(item)
        state = state.copy(actionSheetItem = null)
      },
      onRenameConfirm = { _, newName ->
        onRename(newName)
        state = state.copy(renameTarget = null)
      },
      onRenameDismiss = { state = state.copy(renameTarget = null) },
      onDetailsDismiss = { state = state.copy(detailsTarget = null) },
      onAddToExistingDossier = { _, _ -> },
      onCreateDossierWithItem = { _, _ -> },
      onAddToDossierDismiss = {},
      onRenameDossierConfirm = { _, _ -> },
      onRenameDossierDismiss = {},
      onOpenMergeDossiers = { anchorId ->
        val anchor = anchorId?.let { id -> state.dossiers.firstOrNull { it.id == id } }
        state = state.copy(
          mergeDossiers = MergeDossiersState(
            anchorDossierId = anchor?.id,
            selectedIds = anchor?.let { listOf(it.id) }.orEmpty(),
            targetName = anchor?.name.orEmpty(),
          ),
        )
      },
      onMergeDossierToggle = { dossierId ->
        state.mergeDossiers?.let { merge ->
          val nextSelected = if (dossierId in merge.selectedIds) {
            merge.selectedIds - dossierId
          } else {
            merge.selectedIds + dossierId
          }
          val nextName = if (!merge.hasEditedName) {
            nextSelected.firstOrNull()?.let { id -> state.dossiers.firstOrNull { it.id == id }?.name }.orEmpty()
          } else {
            merge.targetName
          }
          state = state.copy(
            mergeDossiers = merge.copy(selectedIds = nextSelected, targetName = nextName),
          )
        }
      },
      onMergeDossiersNameChange = { name ->
        state.mergeDossiers?.let { merge ->
          state = state.copy(mergeDossiers = merge.copy(targetName = name, hasEditedName = true))
        }
      },
      onMergeDossiersConfirm = {
        state.mergeDossiers?.let { merge ->
          onMergeConfirm(merge.selectedIds, merge.targetName)
          state = state.copy(mergeDossiers = null)
        }
      },
      onMergeDossiersDismiss = { state = state.copy(mergeDossiers = null) },
      onDeleteDossierConfirm = { dossierId ->
        onDeleteDossierConfirm(dossierId)
        state = state.copy(deleteDossierTarget = null)
      },
      onDeleteDossierDismiss = { state = state.copy(deleteDossierTarget = null) },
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
