package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h680dp-xhdpi")
class SfmDuplicateGroupCardTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun duplicateGroupCard_invokesIgnoreToggleAndOpenCallbacksAndTransitionsKeepState() {
    var ignoreClicks = 0
    var toggled = 0
    var opened = 0
    var selectedForTrash by mutableStateOf(false)

    composeTestRule.setContentWithTheme {
      SfmDuplicateGroupCard(
        title = { SfmDuplicateGroupCardDefaults.Title("Exact duplicate · 2 files") },
        rationale = { SfmDuplicateGroupCardDefaults.Rationale("Identical file in 2 folders") },
        headerAction = { SfmDuplicateGroupCardDefaults.IgnoreAction(onClick = { ignoreClicks++ }) },
      ) {
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = "IMG-20250830-WA0001.jpg",
          metaText = "1000 KB · WhatsApp/Media/WhatsApp Images",
          isSelectedForTrash = selectedForTrash,
          onToggle = {
            toggled++
            selectedForTrash = !selectedForTrash
          },
          onOpen = { opened++ },
          leadingContent = {
            SfmFileThumbnail(
              file = null,
              displayName = "IMG-20250830-WA0001.jpg",
              documentType = DocumentType.IMAGE,
              lastModifiedEpochMillis = 0L,
              sizeBytes = 1_000_000L,
              modifier = Modifier.size(40.dp),
            )
          },
        )
      }
    }

    composeTestRule.onNodeWithText("Keep").assertIsDisplayed()
    composeTestRule.onNodeWithText("Ignore").performClick()
    composeTestRule.onNodeWithText("IMG-20250830-WA0001.jpg").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Keep").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("Open IMG-20250830-WA0001.jpg").performClick()

    assertThat(ignoreClicks).isEqualTo(1)
    assertThat(toggled).isEqualTo(1)
    assertThat(opened).isEqualTo(1)
  }

  @Test
  fun duplicate_group_card_variants() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      val typography = MaterialTheme.typography
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmDuplicateGroupCard(
          title = { SfmDuplicateGroupCardDefaults.Title("Exact duplicate · 2 files") },
          rationale = { SfmDuplicateGroupCardDefaults.Rationale("Identical file in 2 folders") },
          headerAction = { SfmDuplicateGroupCardDefaults.IgnoreAction(onClick = {}) },
        ) {
          SfmDuplicateGroupCardDefaults.MemberRow(
            displayName = "IMG-20250830-WA0001.jpg",
            metaText = "1000 KB · WhatsApp/Media/WhatsApp Images",
            isSelectedForTrash = false,
            onToggle = {},
            onOpen = {},
            leadingContent = {
              SfmFileTypeIconBadge(
                type = DocumentType.IMAGE,
                fileName = "IMG-20250830-WA0001.jpg",
                modifier = Modifier.size(40.dp),
              )
            },
          )
          SfmDuplicateGroupCardDefaults.MemberRow(
            displayName = "IMG-20250830-WA0002.jpg",
            metaText = "1000 KB · com.whatsapp/…/WhatsApp Images",
            isSelectedForTrash = true,
            onToggle = {},
            onOpen = {},
            leadingContent = {
              SfmFileTypeIconBadge(
                type = DocumentType.IMAGE,
                fileName = "IMG-20250830-WA0002.jpg",
                modifier = Modifier.size(40.dp),
              )
            },
          )
        }
        SfmDuplicateGroupCard(
          title = { SfmDuplicateGroupCardDefaults.Title("Exact duplicate · 2 files") },
          rationale = { SfmDuplicateGroupCardDefaults.Rationale("Identical file in 2 folders") },
          headerAction = { SfmDuplicateGroupCardDefaults.IgnoreAction(onClick = {}) },
          footerNotice = { SfmDuplicateGroupCardDefaults.AllCopiesTrashNotice() },
          actionContent = {
            SfmTonalButton(
              onClick = {},
              containerColor = colors.tertiary,
              contentColor = colors.onTertiary,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Move all 2 copies to Trash (7.6 MB)", style = typography.labelLargeEmphasized)
            }
          },
        ) {
          SfmDuplicateGroupCardDefaults.MemberRow(
            displayName = "StateFarm_Policy_2026.pdf",
            metaText = "3.8 MB · Documents/2026",
            isSelectedForTrash = true,
            onToggle = {},
            onOpen = {},
            leadingContent = {
              SfmFileTypeIconBadge(
                type = DocumentType.PDF,
                fileName = "StateFarm_Policy_2026.pdf",
                modifier = Modifier.size(40.dp),
              )
            },
          )
          SfmDuplicateGroupCardDefaults.MemberRow(
            displayName = "StateFarm_Policy_2026.pdf",
            metaText = "3.8 MB · Documents/2025",
            isSelectedForTrash = true,
            onToggle = {},
            onOpen = {},
            leadingContent = {
              SfmFileTypeIconBadge(
                type = DocumentType.PDF,
                fileName = "StateFarm_Policy_2026.pdf",
                modifier = Modifier.size(40.dp),
              )
            },
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun memberRow_maintainsEqualHeightBetweenKeepAndCheckedStates() {
    var keepHeightPx = -1
    var checkedHeightPx = -1

    composeTestRule.setContentWithTheme {
      Column {
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = "IMG-20250830-WA0001.jpg",
          metaText = "1000 KB · Folder A",
          isSelectedForTrash = false,
          onToggle = {},
          onOpen = {},
          modifier = Modifier.onSizeChanged { keepHeightPx = it.height },
          leadingContent = {
            SfmFileTypeIconBadge(
              type = DocumentType.IMAGE,
              fileName = "IMG-20250830-WA0001.jpg",
              modifier = Modifier.size(40.dp),
            )
          },
        )
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = "IMG-20250830-WA0002.jpg",
          metaText = "1000 KB · Folder B",
          isSelectedForTrash = true,
          onToggle = {},
          onOpen = {},
          modifier = Modifier.onSizeChanged { checkedHeightPx = it.height },
          leadingContent = {
            SfmFileTypeIconBadge(
              type = DocumentType.IMAGE,
              fileName = "IMG-20250830-WA0002.jpg",
              modifier = Modifier.size(40.dp),
            )
          },
        )
      }
    }

    composeTestRule.waitForIdle()
    assertThat(keepHeightPx).isGreaterThan(0)
    assertThat(keepHeightPx).isEqualTo(checkedHeightPx)
  }

  @Test
  fun footerNotice_remainsComposedDuringExitAnimation() {
    composeTestRule.mainClock.autoAdvance = false
    var showNotice by mutableStateOf(true)

    composeTestRule.setContentWithTheme {
      SfmDuplicateGroupCard(
        title = { SfmDuplicateGroupCardDefaults.Title("Exact duplicate · 2 files") },
        footerNotice = if (showNotice) {
          { SfmDuplicateGroupCardDefaults.AllCopiesTrashNotice() }
        } else {
          null
        },
      ) {
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = "a.pdf",
          metaText = "1 MB · Documents",
          isSelectedForTrash = showNotice,
          onToggle = {},
          onOpen = {},
        )
      }
    }

    composeTestRule.mainClock.advanceTimeBy(500L)
    composeTestRule.onNodeWithText("All copies will move to Trash (always undoable)").assertIsDisplayed()

    composeTestRule.runOnUiThread { showNotice = false }
    composeTestRule.mainClock.advanceTimeBy(50L)
    composeTestRule.onNodeWithText("All copies will move to Trash (always undoable)").assertExists()

    composeTestRule.mainClock.advanceTimeBy(1_000L)
    composeTestRule.onNodeWithText("All copies will move to Trash (always undoable)").assertDoesNotExist()
  }

  @Test
  fun disabledIgnoreAndMemberRow_ignoreClicks() {
    var ignoreClicks = 0
    var toggleClicks = 0

    composeTestRule.setContentWithTheme {
      SfmDuplicateGroupCard(
        title = { SfmDuplicateGroupCardDefaults.Title("Exact duplicate · 2 files") },
        headerAction = {
          SfmDuplicateGroupCardDefaults.IgnoreAction(
            onClick = { ignoreClicks++ },
            enabled = false,
          )
        },
      ) {
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = "locked.pdf",
          metaText = "1 MB · Documents",
          isSelectedForTrash = true,
          onToggle = { toggleClicks++ },
          onOpen = {},
          enabled = false,
        )
      }
    }

    composeTestRule.onNodeWithText("Ignore").performClick()
    composeTestRule.onNodeWithText("locked.pdf").performClick()
    assertThat(ignoreClicks).isEqualTo(0)
    assertThat(toggleClicks).isEqualTo(0)
  }
}
