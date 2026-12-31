package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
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
  fun duplicateGroupCard_invokesIgnoreToggleAndOpenCallbacks() {
    var ignoreClicks = 0
    var toggled = 0
    var opened = 0

    composeTestRule.setContentWithTheme {
      SfmDuplicateGroupCard(
        title = { SfmDuplicateGroupCardDefaults.Title("Exact duplicate · 2 files") },
        rationale = { SfmDuplicateGroupCardDefaults.Rationale("Identical file in 2 folders") },
        headerAction = { SfmDuplicateGroupCardDefaults.IgnoreAction(onClick = { ignoreClicks++ }) },
      ) {
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = "Policy_2026.pdf",
          metaText = "3.8 MB · Documents",
          iconRes = R.drawable.ic_design_pdf,
          isSelectedForTrash = false,
          onToggle = { toggled++ },
          onOpen = { opened++ },
        )
      }
    }

    composeTestRule.onNodeWithText("Ignore").performClick()
    composeTestRule.onNodeWithText("Policy_2026.pdf").performClick()
    composeTestRule.onNodeWithContentDescription("Open Policy_2026.pdf").performClick()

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
            displayName = "StateFarm_Policy_2026.pdf",
            metaText = "3.8 MB · Documents/2026",
            iconRes = R.drawable.ic_design_pdf,
            isSelectedForTrash = false,
            onToggle = {},
            onOpen = {},
          )
          SfmDuplicateGroupCardDefaults.MemberRow(
            displayName = "StateFarm_Policy_2026.pdf",
            metaText = "3.8 MB · Documents/2025",
            iconRes = R.drawable.ic_design_pdf,
            isSelectedForTrash = true,
            onToggle = {},
            onOpen = {},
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
            displayName = "Receipt.pdf",
            metaText = "3.8 MB · WhatsApp",
            iconRes = R.drawable.ic_design_pdf,
            isSelectedForTrash = true,
            onToggle = {},
            onOpen = {},
          )
          SfmDuplicateGroupCardDefaults.MemberRow(
            displayName = "Receipt.pdf",
            metaText = "3.8 MB · Downloads",
            iconRes = R.drawable.ic_design_pdf,
            isSelectedForTrash = true,
            onToggle = {},
            onOpen = {},
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
