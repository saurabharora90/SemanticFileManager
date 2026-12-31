package dev.bongballe.features.files

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.DuplicateKind
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h680dp-xhdpi")
class FileInsightSheetScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun file_deadline_insight_sheet() {
    val sheet = ActiveFileInsightSheet.Deadline(
      insightId = InsightId("deadline:lease"),
      title = "Sign apartment lease renewal",
      dueDateIso = "2027-01-01",
      monthShort = "JAN",
      dayOfMonth = "1",
      relativeDuePhrase = "In 12 days",
      documentId = DocumentId("Download/Lease_2027_Final.pdf"),
      sourceFileName = "Lease_2027_Final.pdf",
      sourceType = DocumentType.PDF,
      contextSnippet = "Renewal signature requested before Jan 1.",
    )
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            FileDeadlineInsightSheetContent(
              sheet = sheet,
              onOpenFile = {},
              onAddToCalendar = {},
              onIgnore = {},
              modifier = Modifier.padding(top = 16.dp),
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun file_duplicate_insight_sheet() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            FileDuplicateInsightSheetContent(
              sheet = sampleDuplicateSheet(allSelected = false),
              onToggleMember = {},
              onOpenMember = {},
              onIgnore = {},
              onMoveSelectedToTrash = {},
              onOpenReviewAndClean = {},
              modifier = Modifier.padding(top = 16.dp),
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun file_duplicate_insight_sheet_all_selected() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            FileDuplicateInsightSheetContent(
              sheet = sampleDuplicateSheet(allSelected = true),
              onToggleMember = {},
              onOpenMember = {},
              onIgnore = {},
              onMoveSelectedToTrash = {},
              onOpenReviewAndClean = {},
              modifier = Modifier.padding(top = 16.dp),
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun file_action_sheet_with_insight_row() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            FileActionSheetContent(
              item = sampleFiles()[2],
              nowEpochMillis = TEST_NOW_MILLIS,
              onShareCleanClick = {},
              onShareClick = {},
              onRenameClick = {},
              onMoveClick = {},
              onCopyClick = {},
              onAddToDossierClick = {},
              onDetailsClick = {},
              onTrashClick = {},
              onBadgeInsightClick = {},
              modifier = Modifier.padding(top = 16.dp),
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  companion object {
    internal fun sampleDuplicateSheet(allSelected: Boolean): ActiveFileInsightSheet.Duplicate =
      ActiveFileInsightSheet.Duplicate(
        insightId = InsightId("dup:policy"),
        kind = DuplicateKind.EXACT,
        title = "Exact duplicate · 2 files",
        rationale = "Identical file in 2 folders",
        members = listOf(
          DuplicateSheetMember(
            documentId = DocumentId("Documents/2026/StateFarm_Policy_2026.pdf"),
            displayName = "StateFarm_Policy_2026.pdf",
            type = DocumentType.PDF,
            sizeBytes = 3_984_588L,
            sourceLabel = "Documents/2026",
            isSelectedForTrash = allSelected,
            isSuggestedKeep = true,
          ),
          DuplicateSheetMember(
            documentId = DocumentId("Documents/2025/StateFarm_Policy_2026.pdf"),
            displayName = "StateFarm_Policy_2026.pdf",
            type = DocumentType.PDF,
            sizeBytes = 3_984_588L,
            sourceLabel = "Documents/2025",
            isSelectedForTrash = true,
            isSuggestedKeep = false,
          ),
        ),
      )
  }
}
