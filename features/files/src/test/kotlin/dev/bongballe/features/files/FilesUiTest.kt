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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.fetch.Fetcher
import coil3.request.Options
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.bongballe.libs.design.FilePreviewKeyer
import dev.bongballe.libs.design.FilePreviewRequest
import dev.bongballe.libs.design.FileThumbnailFetcher
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.IndexProgress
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

    composeTestRule.onNodeWithText("Tax Returns").assertIsDisplayed()
    composeTestRule.onNodeWithText("Due in 12d").assertIsDisplayed()
    composeTestRule.onNodeWithText("Duplicate").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Switch to grid view").performClick()
    composeTestRule.onNodeWithContentDescription("Switch to list view").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").assertDoesNotExist()

    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performTouchInput { longClick() }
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

    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").assertDoesNotExist()
    composeTestRule.onNodeWithText("PayStub_Dec2026.pdf").performTouchInput { longClick() }
    composeTestRule.onNodeWithContentDescription("More actions for PayStub_Dec2026.pdf").performClick()
    composeTestRule.onNodeWithText("Move to Trash").performClick()
    composeTestRule.waitForIdle()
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
  fun filesContent_longPressPreservesRowHeightsForFoldersAndFiles() {
    composeTestRule.setContentWithTheme {
      TestFilesHost()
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

    composeTestRule.onNodeWithText("14.2 MB").assertIsDisplayed()
    composeTestRule.onNodeWithText("8 items").assertIsDisplayed()
    composeTestRule.onNodeWithText("38.6 MB").assertIsDisplayed()
    composeTestRule.onNodeWithText("24 items").assertIsDisplayed()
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
    composeTestRule.onNodeWithText("Folder details").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move to Trash").assertIsDisplayed()
    composeTestRule.onNodeWithText("1 selected").assertDoesNotExist()
  }

  @Test
  fun filesContent_emptyDossiersWhileIndexingShowsProgressInsteadOfAddPrompt() {
    val state = sampleFilesUiState(activeLens = FilesLens.DOSSIERS).copy(
      dossiers = emptyList(),
      reclaimableBytes = 0L,
      indexProgress = IndexProgress.Indexing(processedCount = 12, totalCount = 40),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = state)
    }

    composeTestRule.onNodeWithText("Building your dossiers").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "Please wait for indexing to complete while dossiers are populated. " +
        "You can also check live progress on the Now tab.",
    ).assertIsDisplayed()
    composeTestRule.onNodeWithText("Indexing 12 of 40").assertIsDisplayed()
    composeTestRule.onNodeWithText("No dossiers yet").assertDoesNotExist()
  }

  @Test
  fun filesContent_emptyDossiersWhenIdleShowsEmptyState() {
    val state = sampleFilesUiState(activeLens = FilesLens.DOSSIERS).copy(
      dossiers = emptyList(),
      reclaimableBytes = 0L,
      indexProgress = IndexProgress.Idle,
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = state)
    }

    composeTestRule.onNodeWithText("No dossiers yet").assertIsDisplayed()
    composeTestRule.onNodeWithText("Building your dossiers").assertDoesNotExist()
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
    val inChipRow = androidx.compose.ui.test.hasAnyAncestor(
      SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
    )
    composeTestRule.onNode(hasText("All (4)") and inChipRow).assertIsDisplayed()
    composeTestRule.onNode(hasText("PDFs") and inChipRow).assertIsDisplayed()
    composeTestRule.onNode(hasText("Images") and inChipRow).assertIsDisplayed()
    composeTestRule.onNode(hasText("Download") and inChipRow).assertDoesNotExist()
    composeTestRule.onNode(hasText("WhatsApp") and inChipRow).assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("Unpin dossier").performClick()
    assertThat(pinToggled).isTrue()

    composeTestRule.onNodeWithText("Ask about Apartment...").performClick()
    assertThat(askClicked).isTrue()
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
    composeTestRule.onNodeWithContentDescription("Back to dossiers").assertIsDisplayed().performClick()

    composeTestRule.onNodeWithText("Project 15").assertIsDisplayed()
  }

  @Test
  fun filesContent_folderRowsAndDetailsShowSizeAndOmitWhenUnknown() {
    val unknownFolder = sampleFolders()[0].copy(
      name = "Restricted",
      relativePath = "Android/data",
      sizeBytes = null,
    )
    val state = sampleFilesUiState().copy(
      folders = listOf(sampleFolders()[0], unknownFolder),
    )

    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = state)
    }

    composeTestRule.onNodeWithText("8 items · 14.2 MB · Yesterday").assertIsDisplayed()
    composeTestRule.onNodeWithText("8 items · Yesterday").assertIsDisplayed()

    // Known-size folder shows size in action sheet and details dialog.
    composeTestRule.onNodeWithContentDescription("More actions for Tax Returns").performClick()
    composeTestRule.onNodeWithText("Folder · 8 items · 14.2 MB · Download · Yesterday").assertIsDisplayed()
    composeTestRule.onNodeWithText("Folder details").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Items").assertIsDisplayed()
    composeTestRule.onNodeWithText("8 items").assertIsDisplayed()
    composeTestRule.onNodeWithText("Size").assertIsDisplayed()
    composeTestRule.onNodeWithText("14.2 MB").assertIsDisplayed()
    composeTestRule.onNodeWithText("Done").performClick()

    // Unknown-size folder omits size in action sheet and details dialog.
    composeTestRule.onNodeWithContentDescription("More actions for Restricted").performClick()
    composeTestRule.onNodeWithText("Folder · 8 items · Download · Yesterday").assertIsDisplayed()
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
    composeTestRule.onNodeWithText("Name").performClick()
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
    composeTestRule.onNodeWithText("Name").performClick()
    composeTestRule.onNodeWithText("Newest").performClick()
    assertThat(selectedSort).isEqualTo(FilesSortOrder.NEWEST)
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
  fun filesContent_rootShowsStorageSummaryCardAndLensChips() {
    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = sampleFilesUiState(isAtStorageRoot = true))
    }

    composeTestRule.onNodeWithText("85.2 GB used of 128.0 GB").assertIsDisplayed()
    composeTestRule.onNodeWithText("42.8 GB free").assertIsDisplayed()
    composeTestRule.onNode(hasText("Folders") and hasClickAction()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Dossiers").assertIsDisplayed()
    composeTestRule.onNodeWithText("Types").assertIsDisplayed()
    composeTestRule.onNodeWithText("Trash").assertIsDisplayed()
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

    composeTestRule.onNodeWithText("Dossiers").assertDoesNotExist()
    composeTestRule.onNodeWithText("Types").assertDoesNotExist()
    composeTestRule.onNodeWithText("85.2 GB used of 128.0 GB").assertDoesNotExist()

    val inHorizontalScroll = androidx.compose.ui.test.hasAnyAncestor(
      SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
    )
    composeTestRule.onNode(hasText("Site 2") and inHorizontalScroll).assertIsDisplayed()
    composeTestRule.onNode(hasText("Site 2") and !inHorizontalScroll).assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Sort by Name").performClick()
    composeTestRule.onNodeWithText("Largest").performClick()
    assertThat(selectedSort).isEqualTo(FilesSortOrder.LARGEST)

    composeTestRule.onNodeWithContentDescription("Parent folder").performClick()
    assertThat(navigatedUp).isEqualTo(1)

    composeTestRule.onNodeWithContentDescription("Internal storage root").performClick()
    assertThat(breadcrumbClicked).isEqualTo(root)
  }

  @Test
  fun filesContent_typesLensShowsStorageSummaryWithPercentFooter() {
    composeTestRule.setContentWithTheme {
      TestFilesHost(initialState = sampleFilesUiState(activeLens = FilesLens.TYPES))
    }

    composeTestRule.onNodeWithText("85.2 GB used of 128.0 GB").assertIsDisplayed()
    composeTestRule.onNodeWithText("42.8 GB free").assertIsDisplayed()
    composeTestRule.onNodeWithText("67% used").assertIsDisplayed()
    composeTestRule.onNodeWithText("File types").assertIsDisplayed()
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
  fun fileInsightSheets_showIgnoreAtTopAndAllCopiesNoticeWhenEveryCopySelected() {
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

    composeTestRule.onNodeWithText("Add to calendar").assertIsDisplayed()
    composeTestRule.onNodeWithText("All copies will move to Trash (always undoable)").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move all 2 copies to Trash (7.6 MB)").assertIsDisplayed()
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

    composeTestRule.onNodeWithContentDescription("Switch to grid view").performClick()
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
    val fetchCounts = ConcurrentHashMap<String, AtomicInteger>()
    val imageLoader = createCountingImageLoader(fetchCounts)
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
      waitForLoadedImages(allNames, fetchCounts)

      composeTestRule.onNodeWithContentDescription("Photo_1.png").performTouchInput { longClick() }
      composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()

      val survivors = allNames.drop(1)
      composeTestRule.mainClock.autoAdvance = false
      try {
        composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()

        val pixelCheckFrames = setOf(0, 1, 2, 3, 5, 10, 24)
        for (frame in 0..24) {
          if (frame > 0) {
            composeTestRule.mainClock.advanceTimeBy(16L)
          }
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
        assertThat(fetchCounts[name]?.get()).isEqualTo(1)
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
    val fetchCounts = ConcurrentHashMap<String, AtomicInteger>()
    val imageLoader = createCountingImageLoader(fetchCounts)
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
      waitForLoadedImages(allNames, fetchCounts)

      composeTestRule.onNodeWithContentDescription("Photo_1.png").performTouchInput { longClick() }
      composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
      composeTestRule.onNodeWithContentDescription("Move selected to Trash").performClick()
      composeTestRule.waitForIdle()

      assertThat(
        composeTestRule.onAllNodesWithContentDescription("Photo_1.png").fetchSemanticsNodes(),
      ).isEmpty()
      for (name in allNames.drop(1)) {
        composeTestRule.onAllNodesWithText(name).assertCountEquals(0)
        composeTestRule.onNodeWithContentDescription(name).assertIsDisplayed()
        assertThat(fetchCounts[name]?.get()).isEqualTo(1)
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

  private fun createCountingImageLoader(
    fetchCounts: ConcurrentHashMap<String, AtomicInteger>,
  ): ImageLoader {
    val delegate = FileThumbnailFetcher.Factory(Dispatchers.IO)
    val countingFactory = Fetcher.Factory<FilePreviewRequest> { data, options: Options, loader ->
      val inner = delegate.create(data, options, loader) ?: return@Factory null
      Fetcher {
        fetchCounts.computeIfAbsent(data.file.name) { AtomicInteger(0) }.incrementAndGet()
        inner.fetch()
      }
    }
    return ImageLoader.Builder(RuntimeEnvironment.getApplication())
      .diskCache { null }
      .components {
        add(FilePreviewKeyer())
        add(countingFactory)
      }
      .build()
  }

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
    fetchCounts: ConcurrentHashMap<String, AtomicInteger>,
  ) {
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      names.all { name ->
        composeTestRule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()
      }
    }
    for (name in names) {
      composeTestRule.onAllNodesWithText(name).assertCountEquals(0)
      assertThat(fetchCounts[name]?.get()).isEqualTo(1)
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

  @Composable
  private fun TestFilesHost(
    initialState: FilesUiState = sampleFilesUiState(),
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
    onSortSelect: (FilesSortOrder) -> Unit = {},
    onFileClick: (FileEntryItem) -> Unit = {},
    onBadgeClick: (FileEntryItem) -> Unit = {},
    onSheetInsightClick: (FileEntryItem) -> Unit = {},
    onReviewReclaimable: (String?) -> Unit = {},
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
