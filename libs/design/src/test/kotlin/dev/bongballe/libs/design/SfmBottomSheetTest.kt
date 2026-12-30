package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h720dp-xhdpi")
class SfmBottomSheetTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun displaysExpandedContentByDefault() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        Text("Sheet action item")
      }
    }

    composeTestRule.onNodeWithText("Sheet action item").assertIsDisplayed()
  }

  @Test
  fun acceptsCustomSheetState() {
    var capturedState: SheetState? = null
    composeTestRule.setContentWithTheme {
      val state = rememberSfmBottomSheetState()
      capturedState = state
      SfmModalBottomSheet(
        onDismissRequest = {},
        sheetState = state,
      ) {
        Text("Custom state sheet")
      }
    }

    composeTestRule.onNodeWithText("Custom state sheet").assertIsDisplayed()
    assertThat(capturedState?.currentValue).isEqualTo(SheetValue.Expanded)
  }

  @Test
  fun startsHiddenAndAnimatesToExpanded() {
    var capturedState: SheetState? = null
    composeTestRule.mainClock.autoAdvance = false
    try {
      composeTestRule.setContent {
        SemanticFileManagerTheme(dynamicColor = false) {
          val state = rememberSfmBottomSheetState()
          capturedState = state
          SfmModalBottomSheet(
            onDismissRequest = {},
            sheetState = state,
          ) {
            Text("Animated sheet")
          }
        }
      }

      assertThat(capturedState?.currentValue).isEqualTo(SheetValue.Hidden)

      composeTestRule.mainClock.autoAdvance = true
      composeTestRule.waitForIdle()
      assertThat(capturedState?.currentValue).isEqualTo(SheetValue.Expanded)
      composeTestRule.onNodeWithText("Animated sheet").assertIsDisplayed()
    } finally {
      composeTestRule.mainClock.autoAdvance = true
    }
  }

  @Test
  fun expanded_modal_bottom_sheet() {
    composeTestRule.setContentWithTheme {
      SfmModalBottomSheet(onDismissRequest = {}) {
        SampleShareCleanSheetContent()
      }
    }
    composeTestRule.onNode(isDialog()).captureRoboImage()
  }
}

@Composable
private fun SampleShareCleanSheetContent() {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 24.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        text = "Share Clean",
        style = typography.headlineSmallEmphasized,
      )
      Text(
        text = "Review detected personal details before sharing Lease_2027_Final.pdf.",
        style = typography.bodyMedium,
        color = colors.onSurfaceVariant,
      )
    }
    HorizontalDivider(color = colors.outlineVariant)
    SfmSectionHeader(
      title = { SfmSectionHeaderDefaults.Title("Detected details") },
      trailingContent = {
        SfmStatusBadge(tone = SfmBadgeTone.Neutral) {
          Text(text = "3 items", style = typography.labelSmallEmphasized)
        }
      },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      DetectedDetailRow(
        title = "Account number",
        subtitle = "•••• 4821 · Masked",
        badgeLabel = "Redacted",
        badgeTone = SfmBadgeTone.Secondary,
      )
      DetectedDetailRow(
        title = "Home address",
        subtitle = "742 Evergreen Terrace · Masked",
        badgeLabel = "Redacted",
        badgeTone = SfmBadgeTone.Secondary,
      )
      DetectedDetailRow(
        title = "Phone number",
        subtitle = "(555) 014-8920 · Kept visible",
        badgeLabel = "Review",
        badgeTone = SfmBadgeTone.Warning,
      )
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      SfmOutlinedButton(onClick = {}, modifier = Modifier.weight(1f)) {
        Text(text = "Cancel", style = typography.labelLargeEmphasized)
      }
      SfmPrimaryButton(onClick = {}, modifier = Modifier.weight(1f)) {
        Text(text = "Share clean", style = typography.labelLargeEmphasized)
      }
    }
  }
}

@Composable
private fun DetectedDetailRow(
  title: String,
  subtitle: String,
  badgeLabel: String,
  badgeTone: SfmBadgeTone,
) {
  val typography = MaterialTheme.typography
  SfmListItemCard(
    headlineContent = {
      Text(text = title, style = typography.titleSmallEmphasized)
    },
    supportingContent = {
      Text(
        text = subtitle,
        style = typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    },
    trailingContent = {
      SfmStatusBadge(tone = badgeTone) {
        Text(text = badgeLabel, style = typography.labelSmallEmphasized)
      }
    },
  )
}
