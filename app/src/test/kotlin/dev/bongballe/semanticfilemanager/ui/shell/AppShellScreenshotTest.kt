package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab
import dev.bongballe.semanticfilemanager.navigation.rememberAppNavigationState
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
  fun now_tab_shell() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          AppShell(
            navigationState = rememberAppNavigationState(TopLevelTab.Now),
            indexProgress = IndexProgress.Completed(indexedCount = 128, skippedCount = 42, removedCount = 0),
            isOfflineVerified = true,
            onOpenCommandSearch = {},
            onInspectPermissions = {},
            filesContent = { _, _, _ -> },
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
