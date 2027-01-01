package dev.bongballe.features.cleanup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.design.SfmImageViewerDefaults
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class CleanupUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun cleanupScreen_dispatchesFilterIgnoreAndTrashGroupCallbacks() {
    var ignored: InsightId? = null
    var trashedGroup: InsightId? = null
    var selectedFilter: CleanupFilter? = null

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = samplePopulatedState(),
        onBack = {},
        onSelectFilter = { selectedFilter = it },
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = { ignored = it },
        onTrashDuplicateGroup = { trashedGroup = it },
        onMoveSelectedLargeFilesToTrash = {},
      )
    }

    composeTestRule.onNodeWithText("Duplicates (2)").performClick()
    assertThat(selectedFilter).isEqualTo(CleanupFilter.Duplicates)

    composeTestRule.onAllNodesWithText("Ignore")[0].performClick()
    assertThat(ignored).isEqualTo(InsightId("dup:exact:photo"))

    composeTestRule.onNodeWithText("Move 1 copy to Trash (1000 KB)").performClick()
    assertThat(trashedGroup).isEqualTo(InsightId("dup:exact:photo"))
  }

  @Test
  fun cleanupScreen_showsLargeFilesBottomBarOnlyWhenLargeFileSelected() {
    var movedLarge = 0
    val unselected = samplePopulatedState()
    val selected = unselected.copy(
      activeFilter = CleanupFilter.LargeAndOld,
      largeFiles = unselected.largeFiles.map { it.copy(isSelectedForTrash = true) },
    )
    var uiState by mutableStateOf(unselected.copy(activeFilter = CleanupFilter.LargeAndOld))

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = { movedLarge++ },
      )
    }

    composeTestRule.onNodeWithText("Move 1 large file to Trash (48.0 MB)").assertDoesNotExist()

    composeTestRule.runOnIdle { uiState = selected }

    composeTestRule.onNodeWithText("Move 1 large file to Trash (48.0 MB)").assertIsDisplayed().performClick()
    assertThat(movedLarge).isEqualTo(1)
  }

  @Test
  fun cleanupScreen_largeFilesBottomBarRetainsLabelAndDisablesDuringExit() {
    composeTestRule.mainClock.autoAdvance = false
    val unselected = samplePopulatedState().copy(activeFilter = CleanupFilter.LargeAndOld)
    val selected = unselected.copy(
      largeFiles = unselected.largeFiles.map { it.copy(isSelectedForTrash = true) },
    )
    var uiState by mutableStateOf(selected)
    var moveClicks = 0

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = { moveClicks++ },
      )
    }

    composeTestRule.mainClock.advanceTimeBy(500L)
    composeTestRule.onNodeWithText("Move 1 large file to Trash (48.0 MB)").assertIsDisplayed()

    composeTestRule.runOnUiThread { uiState = unselected }
    composeTestRule.mainClock.advanceTimeBy(50L)
    composeTestRule.onNodeWithText("Move 1 large file to Trash (48.0 MB)").assertExists().performClick()
    assertThat(moveClicks).isEqualTo(0)
    assertThat(
      composeTestRule.onAllNodesWithText("0 large files", substring = true, ignoreCase = true)
        .fetchSemanticsNodes(),
    ).isEmpty()

    composeTestRule.mainClock.advanceTimeBy(1_000L)
    composeTestRule.onNodeWithText("Move 1 large file to Trash (48.0 MB)").assertDoesNotExist()
  }

  @Test
  fun cleanupScreen_focusScrollWaitsUntilLoadedIsTrue() {
    val groups = (0 until 8).map { index ->
      val nameKeep = "Document_${index}_Keep.pdf"
      val nameCopy = "Document_${index}_Copy.pdf"
      CleanupDuplicateGroupUiModel(
        insightId = InsightId("dup:exact:group_$index"),
        kind = DuplicateKind.EXACT,
        title = "Exact duplicate · 2 files",
        rationale = "Identical file in 2 folders",
        isHighlighted = index == 7,
        members = listOf(
          CleanupMemberUiModel(
            documentId = DocumentId("Documents/$nameKeep"),
            displayName = nameKeep,
            type = DocumentType.PDF,
            sizeBytes = 1_000_000L,
            sourceLabel = "Documents",
            isSelectedForTrash = false,
            isSuggestedKeep = true,
          ),
          CleanupMemberUiModel(
            documentId = DocumentId("Download/$nameCopy"),
            displayName = nameCopy,
            type = DocumentType.PDF,
            sizeBytes = 1_000_000L,
            sourceLabel = "Download",
            isSelectedForTrash = true,
            isSuggestedKeep = false,
          ),
        ),
      )
    }
    var uiState by mutableStateOf(
      CleanupUiState(
        loaded = false,
        focusInsightId = "dup:exact:group_7",
        duplicateGroups = groups,
        nowEpochMillis = 1_767_139_200_000L,
      ),
    )

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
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

    composeTestRule.waitForIdle()
    assertThat(composeTestRule.onAllNodesWithText("Document_7_Keep.pdf").fetchSemanticsNodes()).isEmpty()

    composeTestRule.runOnUiThread {
      uiState = uiState.copy(loaded = true)
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Document_7_Keep.pdf").assertIsDisplayed()
  }

  @Test
  fun cleanupScreen_focusScrollRetriesWhenTargetGroupArrivesAfterLoaded() {
    val allGroups = (0 until 8).map { index ->
      val nameKeep = "Document_${index}_Keep.pdf"
      val nameCopy = "Document_${index}_Copy.pdf"
      CleanupDuplicateGroupUiModel(
        insightId = InsightId("dup:exact:group_$index"),
        kind = DuplicateKind.EXACT,
        title = "Exact duplicate · 2 files",
        rationale = "Identical file in 2 folders",
        isHighlighted = index == 7,
        members = listOf(
          CleanupMemberUiModel(
            documentId = DocumentId("Documents/$nameKeep"),
            displayName = nameKeep,
            type = DocumentType.PDF,
            sizeBytes = 1_000_000L,
            sourceLabel = "Documents",
            isSelectedForTrash = false,
            isSuggestedKeep = true,
          ),
          CleanupMemberUiModel(
            documentId = DocumentId("Download/$nameCopy"),
            displayName = nameCopy,
            type = DocumentType.PDF,
            sizeBytes = 1_000_000L,
            sourceLabel = "Download",
            isSelectedForTrash = true,
            isSuggestedKeep = false,
          ),
        ),
      )
    }
    var uiState by mutableStateOf(
      CleanupUiState(
        loaded = true,
        focusInsightId = "dup:exact:group_7",
        duplicateGroups = allGroups.take(6),
        nowEpochMillis = 1_767_139_200_000L,
      ),
    )

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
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

    composeTestRule.waitForIdle()
    assertThat(composeTestRule.onAllNodesWithText("Document_7_Keep.pdf").fetchSemanticsNodes()).isEmpty()

    composeTestRule.runOnUiThread {
      uiState = uiState.copy(duplicateGroups = allGroups)
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Document_7_Keep.pdf").assertIsDisplayed()
  }

  @Test
  fun cleanupScreen_duplicateAndLargeThumbnailsOpenWithoutTogglingSelection() {
    val openedDocs = mutableListOf<DocumentId>()
    val toggledMembers = mutableListOf<Pair<InsightId, DocumentId>>()
    val toggledLarge = mutableListOf<DocumentId>()
    var uiState by mutableStateOf(samplePopulatedState())

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
        onBack = {},
        onSelectFilter = { uiState = uiState.copy(activeFilter = it) },
        onToggleDuplicateMember = { insightId, docId -> toggledMembers.add(insightId to docId) },
        onToggleLargeFile = { docId -> toggledLarge.add(docId) },
        onOpenDuplicateMember = { _, docId -> openedDocs.add(docId) },
        onOpenLargeFile = { docId -> openedDocs.add(docId) },
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = {},
      )
    }

    composeTestRule.onAllNodesWithText("IMG-20250830-WA0001.jpg")[0].performClick()
    assertThat(toggledMembers).containsExactly(
      InsightId("dup:exact:photo") to DocumentId("WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg"),
    )
    assertThat(openedDocs).isEmpty()

    composeTestRule.onNodeWithText("Duplicates (2)").assertIsDisplayed()
    val dupThumbnails = composeTestRule.onAllNodes(
      hasContentDescription("Open IMG-20250830-WA0001.jpg"),
    )
    dupThumbnails[0].performClick()
    assertThat(openedDocs).containsExactly(
      DocumentId("WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg"),
    )
    assertThat(toggledMembers).hasSize(1)

    composeTestRule.runOnIdle {
      uiState = uiState.copy(activeFilter = CleanupFilter.LargeAndOld)
    }
    composeTestRule.onNode(
      hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
    ).performScrollToNode(hasText("Conference_2025.mp4"))

    composeTestRule.onNodeWithContentDescription("Open Conference_2025.mp4").performClick()
    assertThat(openedDocs).containsExactly(
      DocumentId("WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg"),
      DocumentId("Download/Conference_2025.mp4"),
    )
    assertThat(toggledLarge).isEmpty()

    composeTestRule.onNodeWithText("Conference_2025.mp4").performClick()
    assertThat(toggledLarge).containsExactly(DocumentId("Download/Conference_2025.mp4"))
  }

  @Test
  fun cleanupScreen_duplicateImageViewerScopesAndSyncsBackToCard() {
    var uiState by mutableStateOf(samplePopulatedState().copy(activeFilter = CleanupFilter.Similar))
    val toggleMember: (InsightId, DocumentId) -> Unit = { insightId, docId ->
      uiState = uiState.copy(
        duplicateGroups = uiState.duplicateGroups.map { group ->
          if (group.insightId != insightId) {
            group
          } else {
            group.copy(
              members = group.members.map { member ->
                if (member.documentId == docId) {
                  member.copy(isSelectedForTrash = !member.isSelectedForTrash)
                } else {
                  member
                }
              },
            )
          }
        },
      )
    }

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = toggleMember,
        onToggleLargeFile = {},
        onOpenDuplicateMember = { insightId, docId ->
          uiState = uiState.copy(imageViewerTarget = CleanupImageViewerTarget.DuplicateGroup(insightId, docId))
        },
        onOpenLargeFile = {},
        onDismissImageViewer = { uiState = uiState.copy(imageViewerTarget = null) },
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = {},
      )
    }

    composeTestRule.onNodeWithContentDescription("Open receipt_store_highres.png").performClick()
    composeTestRule.waitForIdle()

    // Scoped strictly to the 2 images in the Similar card.
    composeTestRule.onAllNodesWithText("receipt_store_highres.png").assertCountEquals(2)
    composeTestRule.onNodeWithText("1 of 2", substring = true).assertIsDisplayed()
    composeTestRule.onNode(hasText("Keep") and isToggleable()).assertIsOff().performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNode(hasText("Selected for Trash") and isToggleable()).assertIsOn()
    composeTestRule.onAllNodesWithText("All copies will move to Trash").assertCountEquals(2)

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onAllNodesWithText("receipt_store_lowres.jpg").assertCountEquals(2)
    composeTestRule.onNodeWithText("2 of 2", substring = true).assertIsDisplayed()
    composeTestRule.onNode(hasText("Selected for Trash") and isToggleable()).assertIsOn()

    composeTestRule.onNodeWithContentDescription("Close").performClick()
    composeTestRule.waitForIdle()

    // Synced back to the underlying duplicate card.
    composeTestRule.onNodeWithText("All copies will move to Trash").assertIsDisplayed()
    composeTestRule.onNodeWithText("Move all 2 copies to Trash", substring = true).assertIsDisplayed()
  }

  @Test
  fun cleanupScreen_bulkDuplicateSelectionBarAndStickyCtaDispatchCallbacks() {
    val populated = samplePopulatedState()
    val cleared = populated.copy(
      duplicateGroups = populated.duplicateGroups.map { group ->
        if (group.kind == DuplicateKind.EXACT) {
          group.copy(members = group.members.map { it.copy(isSelectedForTrash = false) })
        } else {
          group
        }
      },
    )
    var uiState by mutableStateOf(populated)
    var toggleAllClicks = 0
    var trashSelectedClicks = 0

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDuplicateMember = { _, _ -> },
        onOpenLargeFile = {},
        onIgnoreDuplicateGroup = {},
        onTrashDuplicateGroup = {},
        onMoveSelectedLargeFilesToTrash = {},
        onToggleSelectAllDuplicates = { toggleAllClicks++ },
        onTrashSelectedDuplicates = { trashSelectedClicks++ },
      )
    }

    val expectedCta = "Move 2 duplicates to Trash (${formatByteSize(populated.selectedDuplicateCopyBytes)})"
    composeTestRule.onNodeWithText("2 copies selected · 1 kept per group").assertIsDisplayed()
    composeTestRule.onNodeWithText("Clear all").assertIsDisplayed().performClick()
    assertThat(toggleAllClicks).isEqualTo(1)

    composeTestRule.onNodeWithText(expectedCta).assertIsDisplayed().performClick()
    assertThat(trashSelectedClicks).isEqualTo(1)

    composeTestRule.runOnIdle { uiState = cleared }
    composeTestRule.onNodeWithText("None selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Select all").assertIsDisplayed()
    composeTestRule.onNodeWithText(expectedCta).assertDoesNotExist()
  }

  @Test
  fun cleanupScreen_bulkDuplicateBottomBarShowsAllCopiesNotice() {
    val base = samplePopulatedState()
    val allSelectedFirst = base.copy(
      duplicateGroups = base.duplicateGroups.mapIndexed { idx, group ->
        if (idx == 0) {
          group.copy(members = group.members.map { it.copy(isSelectedForTrash = true) })
        } else {
          group
        }
      },
    )

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = allSelectedFirst,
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

    composeTestRule.onNodeWithText("Some groups have all copies selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("3 copies selected").assertIsDisplayed()
    composeTestRule.onNodeWithText("1 kept per group", substring = true).assertDoesNotExist()
  }

  companion object {
    fun samplePopulatedState(): CleanupUiState = CleanupUiState(
      loaded = true,
      nowEpochMillis = 1_767_139_200_000L,
      duplicateGroups = listOf(
        CleanupDuplicateGroupUiModel(
          insightId = InsightId("dup:exact:photo"),
          kind = DuplicateKind.EXACT,
          title = "Exact duplicate · 2 files",
          rationale = "Identical file in 2 folders",
          members = listOf(
            CleanupMemberUiModel(
              documentId = DocumentId("WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg"),
              displayName = "IMG-20250830-WA0001.jpg",
              type = DocumentType.IMAGE,
              sizeBytes = 1_024_000L,
              sourceLabel = "WhatsApp/Media/WhatsApp Images",
              isSelectedForTrash = false,
              isSuggestedKeep = true,
            ),
            CleanupMemberUiModel(
              documentId = DocumentId(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-20250830-WA0001.jpg",
              ),
              displayName = "IMG-20250830-WA0001.jpg",
              type = DocumentType.IMAGE,
              sizeBytes = 1_024_000L,
              sourceLabel = "com.whatsapp/…/WhatsApp Images",
              isSelectedForTrash = true,
              isSuggestedKeep = false,
            ),
          ),
        ),
        CleanupDuplicateGroupUiModel(
          insightId = InsightId("dup:exact:invoice"),
          kind = DuplicateKind.EXACT,
          title = "Exact duplicate · 2 files",
          rationale = "Identical file in 2 folders",
          members = listOf(
            CleanupMemberUiModel(
              documentId = DocumentId("Documents/Tax_Invoice_2026.pdf"),
              displayName = "Tax_Invoice_2026.pdf",
              type = DocumentType.PDF,
              sizeBytes = 2_048_000L,
              sourceLabel = "Documents",
              isSelectedForTrash = false,
              isSuggestedKeep = true,
            ),
            CleanupMemberUiModel(
              documentId = DocumentId("Download/Tax_Invoice_2026.pdf"),
              displayName = "Tax_Invoice_2026.pdf",
              type = DocumentType.PDF,
              sizeBytes = 2_048_000L,
              sourceLabel = "Download",
              isSelectedForTrash = true,
              isSuggestedKeep = false,
            ),
          ),
        ),
        CleanupDuplicateGroupUiModel(
          insightId = InsightId("dup:near:receipt"),
          kind = DuplicateKind.NEAR,
          title = "Similar files · 2 files",
          rationale = "Visually or closely matching files, keeping best copy",
          members = listOf(
            CleanupMemberUiModel(
              documentId = DocumentId("Pictures/Screenshots/receipt_store_highres.png"),
              displayName = "receipt_store_highres.png",
              type = DocumentType.IMAGE,
              sizeBytes = 2_400_000L,
              sourceLabel = "Screenshots",
              isSelectedForTrash = false,
              isSuggestedKeep = true,
            ),
            CleanupMemberUiModel(
              documentId = DocumentId("Download/receipt_store_lowres.jpg"),
              displayName = "receipt_store_lowres.jpg",
              type = DocumentType.IMAGE,
              sizeBytes = 982_000L,
              sourceLabel = "Download",
              isSelectedForTrash = true,
              isSuggestedKeep = false,
            ),
          ),
        ),
        CleanupDuplicateGroupUiModel(
          insightId = InsightId("dup:version:lease"),
          kind = DuplicateKind.VERSION_CHAIN,
          title = "Version chain · 2 files",
          rationale = "Same document family, keeping newest copy",
          members = listOf(
            CleanupMemberUiModel(
              documentId = DocumentId("Documents/Lease_2027_Signed.pdf"),
              displayName = "Lease_2027_Signed.pdf",
              type = DocumentType.PDF,
              sizeBytes = 2_400_000L,
              sourceLabel = "Documents",
              isSelectedForTrash = false,
              isSuggestedKeep = true,
            ),
            CleanupMemberUiModel(
              documentId = DocumentId("Download/Lease_2027_final.pdf"),
              displayName = "Lease_2027_final.pdf",
              type = DocumentType.PDF,
              sizeBytes = 2_516_582L,
              sourceLabel = "Download",
              isSelectedForTrash = true,
              isSuggestedKeep = false,
            ),
          ),
        ),
      ),
      largeFiles = listOf(
        CleanupLargeFileUiModel(
          documentId = DocumentId("Download/Conference_2025.mp4"),
          displayName = "Conference_2025.mp4",
          type = DocumentType.OTHER,
          sizeBytes = 48L * 1_024L * 1_024L,
          lastModifiedEpochMillis = 1_750_000_000_000L,
          sourceLabel = "Download",
          isSelectedForTrash = false,
        ),
      ),
    )
  }
}
