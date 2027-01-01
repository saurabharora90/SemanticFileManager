package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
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
                  SfmTopBar(
                    title = { SfmTopBarDefaults.Title("Now") },
                    actions = {
                      SfmTopBarDefaults.ActionPill {
                        SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
                      }
                    },
                  )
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

  @Test
  fun files_tab_shell_collapsed() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          AppShell(
            navigationState = rememberAppNavigationState(TopLevelTab.Files),
            onOpenCommandSearch = {},
            dockScrollState = rememberFloatingDockScrollState(initialCollapsed = true),
            nowContent = { _, _ -> },
            filesContent = { innerPadding, _, filesModifier ->
              LazyColumn(
                modifier = filesModifier.padding(horizontal = 16.dp),
                contentPadding = innerPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                items(18) { index ->
                  Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                  ) {
                    Text(
                      text = "Document_${index + 1}.pdf",
                      style = MaterialTheme.typography.bodyLarge,
                      modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                    )
                  }
                }
              }
            },
            settingsContent = { _, _ -> },
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun now_tab_shell_collapsed() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          AppShell(
            navigationState = rememberAppNavigationState(TopLevelTab.Now),
            onOpenCommandSearch = {},
            dockScrollState = rememberFloatingDockScrollState(initialCollapsed = true),
            nowContent = { _, nowModifier ->
              SfmNestedScaffold(modifier = nowModifier) { innerPadding ->
                LazyColumn(
                  modifier = Modifier.padding(horizontal = 16.dp),
                  contentPadding = innerPadding,
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  items(18) { index ->
                    Surface(
                      modifier = Modifier.fillMaxWidth(),
                      shape = MaterialTheme.shapes.large,
                      color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                      Text(
                        text = "Recent_Update_${index + 1}.pdf",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                      )
                    }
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

  @Test
  fun now_tab_shell_search_spotlight() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          AppShell(
            navigationState = rememberAppNavigationState(TopLevelTab.Now),
            onOpenCommandSearch = {},
            highlightCommandBar = true,
            showSearchCallout = true,
            nowContent = { onOpenSettings, nowModifier ->
              SfmNestedScaffold(modifier = nowModifier) { innerPadding ->
                Column(
                  modifier = Modifier
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                  verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                  SfmTopBar(
                    title = { SfmTopBarDefaults.Title("Now") },
                    actions = {
                      SfmTopBarDefaults.ActionPill {
                        SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
                      }
                    },
                  )
                  Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                  ) {
                    Text(
                      text = "Ready to search content",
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
