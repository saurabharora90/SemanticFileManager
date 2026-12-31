package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.design.SfmNestedScaffold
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
            onOpenCommandSearch = {},
            nowContent = { onOpenSettings, nowModifier ->
              SfmNestedScaffold(modifier = nowModifier) { innerPadding ->
                Column(
                  modifier = Modifier
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                  verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                  TopLevelHeader(title = "Now", onOpenSettings = onOpenSettings)
                  Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                  ) {
                    Text(
                      text = "Active tab content",
                      style = MaterialTheme.typography.bodyLarge,
                      modifier = Modifier.padding(20.dp),
                    )
                  }
                }
              }
            },
            filesContent = { _, _, _ -> },
            settingsContent = { _, _ -> },
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
