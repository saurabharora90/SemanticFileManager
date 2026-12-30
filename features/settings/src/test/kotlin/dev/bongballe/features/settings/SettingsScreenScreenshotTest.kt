package dev.bongballe.features.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h1120dp-xhdpi")
class SettingsScreenScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun settings_screen_ready() {
    composeTestRule.setContentWithTheme {
      SettingsScreenContent(
        uiState = SettingsTestFixtures.readyUiState,
        notificationsGranted = true,
        onBack = {},
        onOpenNotificationSettings = {},
        onOpenLocalAiModel = {},
        onOcrEnabledChange = {},
        onOvernightEnrichmentChange = {},
        onOpenIndexInspector = {},
        onOpenExcludedFolders = {},
        onOpenWipeIndex = {},
        onDeadlineRemindersChange = {},
        onDuplicateAlertsChange = {},
        onWeeklyStorageDigestChange = {},
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  @Config(qualifiers = "w412dp-h1240dp-xhdpi")
  fun settings_screen_unavailable_and_notifications_off() {
    composeTestRule.setContentWithTheme {
      SettingsScreenContent(
        uiState = SettingsTestFixtures.unavailableUiState,
        notificationsGranted = false,
        onBack = {},
        onOpenNotificationSettings = {},
        onOpenLocalAiModel = {},
        onOcrEnabledChange = {},
        onOvernightEnrichmentChange = {},
        onOpenIndexInspector = {},
        onOpenExcludedFolders = {},
        onOpenWipeIndex = {},
        onDeadlineRemindersChange = {},
        onDuplicateAlertsChange = {},
        onWeeklyStorageDigestChange = {},
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
