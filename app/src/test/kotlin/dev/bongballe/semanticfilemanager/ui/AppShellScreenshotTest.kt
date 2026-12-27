package dev.bongballe.semanticfilemanager.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.semanticfilemanager.ui.onboarding.OnboardingScreenPreview
import dev.bongballe.semanticfilemanager.ui.shell.NowTabShellPreview
import dev.bongballe.semanticfilemanager.ui.shell.SettingsScreenPreview
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class AppShellScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun onboarding_screen() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        OnboardingScreenPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun now_tab_shell() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        NowTabShellPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun settings_screen() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SettingsScreenPreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
