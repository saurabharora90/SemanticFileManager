package dev.bongballe.features.cleanup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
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
  fun cleanupScreen_usesUndoableCopyAndTriggersActions() {
    var ignored: InsightId? = null
    var moved = 0
    var selectedFilter: CleanupFilter? = null

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = samplePopulatedState(),
        onBack = {},
        onSelectFilter = { selectedFilter = it },
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDocument = {},
        onIgnoreDuplicateGroup = { ignored = it },
        onMoveSelectedToTrash = { moved++ },
      )
    }

    composeTestRule.onNodeWithText("Review & clean").assertIsDisplayed()
    composeTestRule.onNodeWithText("2 files selected · Always undoable").assertIsDisplayed()
    assertThat(
      composeTestRule.onAllNodesWithText("will be freed", substring = true, ignoreCase = true)
        .fetchSemanticsNodes(),
    ).isEmpty()

    composeTestRule.onNodeWithText("Duplicates").performClick()
    assertThat(selectedFilter).isEqualTo(CleanupFilter.Duplicates)

    composeTestRule.onAllNodesWithText("Ignore")[1].performClick()
    assertThat(ignored).isEqualTo(InsightId("dup:exact:policy"))

    composeTestRule.onNodeWithText("Move 2 files to Trash (6.2 MB)").performClick()
    assertThat(moved).isEqualTo(1)
  }

  @Test
  fun cleanupScreen_rendersEmptyState() {
    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = CleanupUiState(loaded = true),
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDocument = {},
        onIgnoreDuplicateGroup = {},
        onMoveSelectedToTrash = {},
      )
    }

    composeTestRule.onNodeWithText("Everything looks tidy").assertIsDisplayed()
  }

  @Test
  fun cleanupScreen_showsAllCopiesTrashNoticeOnlyWhenAllMembersSelected() {
    val allCheckedState = samplePopulatedState().let { state ->
      state.copy(
        duplicateGroups = state.duplicateGroups.mapIndexed { idx, group ->
          if (idx == 0) {
            group.copy(members = group.members.map { it.copy(isSelectedForTrash = true) })
          } else {
            group
          }
        },
      )
    }

    var uiState by mutableStateOf(samplePopulatedState())

    composeTestRule.setContentWithTheme {
      CleanupScreenContent(
        uiState = uiState,
        onBack = {},
        onSelectFilter = {},
        onToggleDuplicateMember = { _, _ -> },
        onToggleLargeFile = {},
        onOpenDocument = {},
        onIgnoreDuplicateGroup = {},
        onMoveSelectedToTrash = {},
      )
    }

    composeTestRule.onNodeWithText("All copies will move to Trash (always undoable)").assertDoesNotExist()

    composeTestRule.runOnIdle { uiState = allCheckedState }

    composeTestRule.onNodeWithText("All copies will move to Trash (always undoable)").assertIsDisplayed()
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
            sourceLabel = "Downloads",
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
        onOpenDocument = {},
        onIgnoreDuplicateGroup = {},
        onMoveSelectedToTrash = {},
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

  companion object {
    fun samplePopulatedState(): CleanupUiState = CleanupUiState(
      loaded = true,
      nowEpochMillis = 1_767_139_200_000L,
      duplicateGroups = listOf(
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
              sourceLabel = "Downloads",
              isSelectedForTrash = true,
              isSuggestedKeep = false,
            ),
          ),
        ),
        CleanupDuplicateGroupUiModel(
          insightId = InsightId("dup:exact:policy"),
          kind = DuplicateKind.EXACT,
          title = "Exact duplicate · 2 files",
          rationale = "Identical file in 2 folders",
          members = listOf(
            CleanupMemberUiModel(
              documentId = DocumentId("Documents/StateFarm_Policy_2026.pdf"),
              displayName = "StateFarm_Policy_2026.pdf",
              type = DocumentType.PDF,
              sizeBytes = 3_984_588L,
              sourceLabel = "Documents",
              isSelectedForTrash = false,
              isSuggestedKeep = true,
            ),
            CleanupMemberUiModel(
              documentId = DocumentId("Download/StateFarm_Policy_2026.pdf"),
              displayName = "StateFarm_Policy_2026.pdf",
              type = DocumentType.PDF,
              sizeBytes = 3_984_588L,
              sourceLabel = "Downloads",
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
          sourceLabel = "Downloads",
          isSelectedForTrash = false,
        ),
      ),
    )
  }
}
