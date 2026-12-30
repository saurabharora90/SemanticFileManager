package dev.bongballe.semanticfilemanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.screenshot.setContentWithTheme
import dev.bongballe.semanticfilemanager.navigation.rememberAppNavigationState
import dev.bongballe.semanticfilemanager.ui.onboarding.OnboardingScreen
import dev.bongballe.semanticfilemanager.ui.onboarding.OnboardingStep
import dev.bongballe.semanticfilemanager.ui.shell.AppShell
import dev.bongballe.semanticfilemanager.ui.shell.TopLevelHeader
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class AppShellUiTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun onboarding_showsRationaleOpensExplainerSheetAndTriggersGrantCallback() {
    var grantClicks = 0
    composeTestRule.setContentWithTheme {
      OnboardingScreen(
        hasAllFilesAccess = false,
        onboardingCompleted = false,
        showNotificationStep = true,
        indexProgress = IndexProgress.Idle,
        onGrantAccessClick = { grantClicks++ },
        onAllowNotificationsClick = {},
        onSkipNotificationsClick = {},
        initialStep = OnboardingStep.StorageAccess,
      )
    }

    composeTestRule.onNodeWithText("Allow access to your files").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("All files access").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Private on-device AI").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithText("Learn how permissions work").performClick()
    composeTestRule.onNodeWithText("How permissions work").assertIsDisplayed()
    composeTestRule.onNodeWithText("Got it").performClick()

    composeTestRule.onNodeWithText("Grant file access").performClick()
    assertThat(grantClicks).isEqualTo(1)
  }

  @Test
  fun appShell_switchesTwoTabsAndHidesChromeOnSettings() {
    var commandClicks = 0
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState()
      AppShell(
        navigationState = navState,
        indexProgress = IndexProgress.Completed(indexedCount = 42, skippedCount = 5, removedCount = 0),
        onOpenCommandSearch = { commandClicks++ },
        filesContent = { innerPadding, onOpenSettings, filesModifier ->
          Column(modifier = filesModifier.padding(innerPadding)) {
            TopLevelHeader(title = "Files", onOpenSettings = onOpenSettings)
            Text("Files Content Stub")
          }
        },
        settingsContent = { onBack, settingsModifier ->
          Column(modifier = settingsModifier) {
            TopLevelHeader(title = "Settings Stub", onOpenSettings = onBack)
          }
        },
      )
    }

    // Two bottom tabs + floating Command Bar; no 3rd Settings tab.
    composeTestRule.onNode(hasText("Now") and !isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Search or ask your files...").assertIsDisplayed()
    assertThat(composeTestRule.onAllNodesWithText("Settings").fetchSemanticsNodes()).isEmpty()

    composeTestRule.onNodeWithText("Search or ask your files...").performClick()
    assertThat(commandClicks).isEqualTo(1)

    // Switch to Files tab and verify top-level header + content.
    composeTestRule.onNode(hasText("Files") and isSelectable()).performClick()
    composeTestRule.onNode(hasText("Files") and !isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Files Content Stub").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Settings").performClick()
    composeTestRule.onNodeWithText("Settings Stub").assertIsDisplayed()
    composeTestRule.onNodeWithText("Search or ask your files...").assertDoesNotExist()
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()

    composeTestRule.onNodeWithContentDescription("Settings").performClick()
    composeTestRule.onNodeWithText("Files Content Stub").assertIsDisplayed()
    composeTestRule.onNodeWithText("Search or ask your files...").assertIsDisplayed()
  }

  @Test
  fun appShell_hidesBottomChromeWhenRequested() {
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState()
      AppShell(
        navigationState = navState,
        indexProgress = IndexProgress.Idle,
        onOpenCommandSearch = {},
        hideBottomChrome = true,
        filesContent = { _, _, _ -> Text("Files Content") },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithText("Search or ask your files...").assertDoesNotExist()
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertDoesNotExist()
  }

  @Test
  fun indexStatusCard_showsDeferredCameraCopyAndTriggersScanNow() {
    var scanClicks = 0
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState()
      AppShell(
        navigationState = navState,
        indexProgress = IndexProgress.Completed(
          indexedCount = 12,
          skippedCount = 3,
          removedCount = 0,
          deferredCameraCount = 47,
          pendingOcrModelCount = 2,
        ),
        onOpenCommandSearch = {},
        onScanPhotosNow = { scanClicks++ },
        filesContent = { _, _, _ -> Text("Files Content") },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithText("Documents up to date").assertIsDisplayed()
    composeTestRule.onNodeWithText(
      "47 camera photos queued to scan while charging and idle. " +
        "2 files waiting for an on-device OCR model download.",
    ).assertIsDisplayed()
    composeTestRule.onNodeWithText("Scan photos now").performClick()
    assertThat(scanClicks).isEqualTo(1)
  }
}
