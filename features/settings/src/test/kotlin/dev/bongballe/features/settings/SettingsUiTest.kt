package dev.bongballe.features.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class SettingsUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun settingsScreen_dispatchesToggleAndNotificationSettingsCallbacks() {
    var ocrToggled: Boolean? = null
    var smartLabelsToggled: Boolean? = null
    var deadlineToggled: Boolean? = null
    var duplicateToggled: Boolean? = null
    var digestToggled: Boolean? = null
    var openedNotificationSettings = 0

    composeTestRule.setContentWithTheme {
      SettingsScreenContent(
        uiState = SettingsTestFixtures.readyUiState,
        notificationsGranted = false,
        onBack = {},
        onOpenNotificationSettings = { openedNotificationSettings++ },
        onOpenLocalAiModel = {},
        onOcrEnabledChange = { ocrToggled = it },
        onSmartDossierLabelsChange = { smartLabelsToggled = it },
        onOpenIndexInspector = {},
        onOpenExcludedFolders = {},
        onOpenWipeIndex = {},
        onDeadlineRemindersChange = { deadlineToggled = it },
        onDuplicateAlertsChange = { duplicateToggled = it },
        onWeeklyStorageDigestChange = { digestToggled = it },
      )
    }

    composeTestRule.onNodeWithText("OCR for screenshots & scans").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Smart collection names").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Open settings").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Deadline reminders").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Duplicate alerts").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Weekly storage digest").performScrollTo().performClick()

    assertThat(openedNotificationSettings).isEqualTo(1)
    assertThat(ocrToggled).isFalse()
    assertThat(smartLabelsToggled).isFalse()
    assertThat(deadlineToggled).isFalse()
    assertThat(duplicateToggled).isFalse()
    assertThat(digestToggled).isTrue()
  }

  @Test
  fun settingsScreen_hidesVersionFooterWhenDebugVersionLabelIsNull() {
    composeTestRule.setContentWithTheme {
      SettingsScreenContent(
        uiState = SettingsTestFixtures.readyUiState.copy(debugVersionLabel = null),
        notificationsGranted = true,
        onBack = {},
        onOpenNotificationSettings = {},
        onOpenLocalAiModel = {},
        onOcrEnabledChange = {},
        onSmartDossierLabelsChange = {},
        onOpenIndexInspector = {},
        onOpenExcludedFolders = {},
        onOpenWipeIndex = {},
        onDeadlineRemindersChange = {},
        onDuplicateAlertsChange = {},
        onWeeklyStorageDigestChange = {},
      )
    }

    assertThat(composeTestRule.onAllNodesWithText("Version ", substring = true).fetchSemanticsNodes())
      .isEmpty()
  }

  @Test
  fun localAiModelSheet_gatesActivateButtonByAvailabilityAndPreparingState() {
    var prepared = 0
    var availability by mutableStateOf<LlmAvailability>(LlmAvailability.Downloadable)
    var isPreparing by mutableStateOf(false)

    composeTestRule.setContentWithTheme {
      LocalAiModelSheetContent(
        localModel = formatLocalModelSummary(availability),
        embedderStatus = SettingsTestFixtures.readyUiState.embedderStatus,
        indexedEmbedderSignature = "embedding-gemma-256d",
        isPreparingLocalModel = isPreparing,
        onClose = {},
        onPrepareLocalModel = { prepared++ },
      )
    }

    composeTestRule.onNodeWithText("Activate Gemini Nano").assertIsEnabled().performClick()
    assertThat(prepared).isEqualTo(1)

    composeTestRule.runOnIdle { isPreparing = true }
    composeTestRule.onNodeWithText("Activate Gemini Nano").assertIsNotEnabled()

    composeTestRule.runOnIdle {
      isPreparing = false
      availability = LlmAvailability.Ready("Gemini Nano")
    }
    composeTestRule.onNodeWithText("Activate Gemini Nano").assertDoesNotExist()
  }

  @Test
  fun excludedFoldersSheet_triggersAddAndRemove() {
    var added = 0
    var removed: String? = null

    composeTestRule.setContentWithTheme {
      ExcludedFoldersSheetContent(
        excludedDirs = listOf("DCIM/Work"),
        onAddFolder = { added++ },
        onRemoveFolder = { removed = it },
        onClose = {},
      )
    }

    composeTestRule.onNodeWithText("Remove").performClick()
    composeTestRule.onNodeWithText("Add folder").performClick()

    assertThat(removed).isEqualTo("DCIM/Work")
    assertThat(added).isEqualTo(1)
  }
}
