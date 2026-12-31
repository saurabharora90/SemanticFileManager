package dev.bongballe.features.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.EmbedderDescriptor
import dev.bongballe.data.embedding.EmbedderStatus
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
  fun settingsScreen_rendersSectionsWithoutInternetPermissionCopyOrInspectButton() {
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

    composeTestRule.onNodeWithText("On-device privacy").assertIsDisplayed()
    assertThat(composeTestRule.onAllNodesWithText("Inspect permissions", substring = true).fetchSemanticsNodes())
      .isEmpty()
    assertThat(
      composeTestRule.onAllNodesWithText("INTERNET", substring = true, ignoreCase = true).fetchSemanticsNodes(),
    )
      .isEmpty()

    composeTestRule.onNodeWithText("On-device intelligence").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Gemini Nano · Ready").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("OCR for screenshots & scans").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Smart collection names").performScrollTo().performClick()

    composeTestRule.onNodeWithText("Index & folders").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("1,482 files · 38.0 MB").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("2 folders").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Wipe AI index").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithText("Proactive insights").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Open settings").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Deadline reminders").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Duplicate alerts").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Weekly storage digest").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Version 0.1.0 (1) · debug").performScrollTo().assertIsDisplayed()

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
  fun localAiModelSheet_showsActivateButtonWhenDownloadableAndTriggersCallback() {
    var prepared = 0

    composeTestRule.setContentWithTheme {
      LocalAiModelSheetContent(
        localModel = formatLocalModelSummary(dev.bongballe.libs.model.LlmAvailability.Downloadable),
        embedderStatus = SettingsTestFixtures.readyUiState.embedderStatus,
        indexedEmbedderSignature = "embedding-gemma-256d",
        onClose = {},
        onPrepareLocalModel = { prepared++ },
      )
    }

    composeTestRule.onNodeWithText("Set up").assertIsDisplayed()
    composeTestRule.onNodeWithText("Activate Gemini Nano").performClick()
    assertThat(prepared).isEqualTo(1)
  }

  @Test
  fun indexInspectorSheet_formatsCountsAndTriggersScanAllFilesNow() {
    var scanned = 0

    composeTestRule.setContentWithTheme {
      IndexInspectorSheetContent(
        stats = SettingsTestFixtures.sampleStats,
        progress = SettingsTestFixtures.readyUiState.indexProgress,
        embedderStatus = SettingsTestFixtures.readyUiState.embedderStatus,
        onScanAllFilesNow = { scanned++ },
        onClose = {},
      )
    }
    composeTestRule.onNodeWithText("1,310").assertIsDisplayed()
    composeTestRule.onNodeWithText("8,940").assertIsDisplayed()
    composeTestRule.onNodeWithText("Scan all files now").performClick()
    assertThat(scanned).isEqualTo(1)
  }

  @Test
  fun embedderStatusFormatting_staysConsistentAcrossModelAndInspectorSheets() {
    val ready = EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256))
    assertThat(formatEmbedderStatusForModelSheet(ready, "embedding-gemma-256d"))
      .isEqualTo("Active (embedding-gemma-256d)")
    assertThat(formatEmbedderStatusForInspector(ready, "embedding-gemma-256d"))
      .isEqualTo("embedding-gemma-256d")
    assertThat(formatEmbedderStatusForModelSheet(ready, null))
      .isEqualTo("Ready (embedding-gemma-256d)")
    assertThat(formatEmbedderStatusForInspector(ready, null))
      .isEqualTo("Ready (pending next scan)")
    assertThat(formatEmbedderStatusForModelSheet(EmbedderStatus.DownloadPending, null))
      .isEqualTo("Pending model download (BM25 active)")
    assertThat(formatEmbedderStatusForInspector(EmbedderStatus.DownloadPending, null))
      .isEqualTo("Pending download (BM25)")
    assertThat(formatEmbedderStatusForModelSheet(EmbedderStatus.Downloading, null))
      .isEqualTo("Downloading model (BM25 active)")
    assertThat(formatEmbedderStatusForInspector(EmbedderStatus.Downloading, null))
      .isEqualTo("Downloading (BM25)")
    assertThat(formatEmbedderStatusForModelSheet(EmbedderStatus.QuotaExceeded, null))
      .isEqualTo("Temporarily paused (quota limit; BM25 active)")
    assertThat(formatEmbedderStatusForInspector(EmbedderStatus.QuotaExceeded, null))
      .isEqualTo("Paused: quota (BM25)")
    assertThat(formatEmbedderStatusForModelSheet(EmbedderStatus.TransientError(), null))
      .isEqualTo("Temporarily unavailable (BM25 active)")
    assertThat(formatEmbedderStatusForInspector(EmbedderStatus.TransientError(), null))
      .isEqualTo("Temporarily unavailable (BM25)")
    assertThat(formatEmbedderStatusForModelSheet(EmbedderStatus.Unavailable, null))
      .isEqualTo("Keyword-only (BM25)")
    assertThat(formatEmbedderStatusForInspector(EmbedderStatus.Unavailable, null))
      .isEqualTo("Keyword-only (BM25)")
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

    composeTestRule.onNodeWithText("DCIM/Work").assertIsDisplayed()
    composeTestRule.onNodeWithText("Remove").performClick()
    composeTestRule.onNodeWithText("Add folder").performClick()

    assertThat(removed).isEqualTo("DCIM/Work")
    assertThat(added).isEqualTo(1)
  }

  @Test
  fun wipeIndexConfirmDialog_triggersConfirm() {
    var confirmed = 0

    composeTestRule.setContentWithTheme {
      WipeIndexConfirmDialog(
        totalDocuments = 1_482,
        onConfirm = { confirmed++ },
        onDismiss = {},
      )
    }

    composeTestRule.onNodeWithText("Wipe AI index?").assertIsDisplayed()
    composeTestRule.onNodeWithText("Wipe index").performClick()
    assertThat(confirmed).isEqualTo(1)
  }
}
