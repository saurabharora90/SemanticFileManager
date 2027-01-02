package dev.bongballe.semanticfilemanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.design.SfmNestedScaffold
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.screenshot.setContentWithTheme
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab
import dev.bongballe.semanticfilemanager.navigation.rememberAppNavigationState
import dev.bongballe.semanticfilemanager.ui.shell.AppShell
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
  fun appShell_switchesTwoTabsAndHidesChromeOnSettings() {
    var commandClicks = 0
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState()
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = { commandClicks++ },
        nowContent = { onOpenSettings, nowModifier ->
          SfmNestedScaffold(modifier = nowModifier) { innerPadding ->
            Column(modifier = Modifier.padding(innerPadding)) {
              SfmTopBar(
                title = { SfmTopBarDefaults.Title("Now") },
                actions = {
                  SfmTopBarDefaults.ActionPill {
                    SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
                  }
                },
              )
              Text("Now Content Stub")
            }
          }
        },
        filesContent = { innerPadding, onOpenSettings, filesModifier ->
          Column(modifier = filesModifier.padding(innerPadding)) {
            SfmTopBar(
              title = { SfmTopBarDefaults.Title("Files") },
              actions = {
                SfmTopBarDefaults.ActionPill {
                  SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
                }
              },
            )
            Text("Files Content Stub")
          }
        },
        settingsContent = { onBack, settingsModifier ->
          Column(modifier = settingsModifier) {
            SfmTopBar(
              title = { SfmTopBarDefaults.Title("Settings Stub") },
              actions = {
                SfmTopBarDefaults.ActionPill {
                  SfmTopBarDefaults.SettingsButton(onClick = onBack)
                }
              },
            )
          }
        },
      )
    }

    // Two bottom tabs + floating Command Bar; no 3rd Settings tab.
    composeTestRule.onNode(hasText("Now") and !isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertIsDisplayed()
    assertThat(composeTestRule.onAllNodesWithText("Settings").fetchSemanticsNodes()).isEmpty()

    composeTestRule.onNodeWithText("Search / Ask").performClick()
    assertThat(commandClicks).isEqualTo(1)

    // Switch to Files tab and verify top-level header + content.
    composeTestRule.onNode(hasText("Files") and isSelectable()).performClick()
    composeTestRule.onNode(hasText("Files") and !isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Files Content Stub").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Settings").performClick()
    composeTestRule.onNodeWithText("Settings Stub").assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertDoesNotExist()
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()

    composeTestRule.onNodeWithContentDescription("Settings").performClick()
    composeTestRule.onNodeWithText("Files Content Stub").assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertIsDisplayed()
  }

  @Test
  fun appShell_hidesBottomChromeWhenRequested() {
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState()
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = {},
        hideBottomChrome = true,
        nowContent = { _, _ -> Text("Now Content") },
        filesContent = { _, _, _ -> Text("Files Content") },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithText("Search / Ask").assertDoesNotExist()
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertDoesNotExist()
  }

  @Test
  fun appShell_collapsesDockOnScrollDownAndExpandsOnScrollUp() {
    var commandClicks = 0
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState(startTab = TopLevelTab.Files)
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = { commandClicks++ },
        nowContent = { _, _ -> Text("Now Content") },
        filesContent = { innerPadding, _, filesModifier ->
          LazyColumn(
            modifier = filesModifier.testTag("filesScrollList"),
            contentPadding = innerPadding,
          ) {
            items(30) { index ->
              Text(
                text = "File row $index",
                modifier = Modifier
                  .fillMaxWidth()
                  .height(64.dp)
                  .padding(horizontal = 16.dp),
              )
            }
          }
        },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithTag("filesScrollList").performTouchInput { swipeUp() }
    composeTestRule.waitForIdle()

    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertDoesNotExist()
    composeTestRule.onNodeWithText("Search / Ask").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("Files").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Search / Ask").assertIsDisplayed().performClick()
    assertThat(commandClicks).isEqualTo(1)

    composeTestRule.onNodeWithTag("filesScrollList").performTouchInput { swipeDown() }
    composeTestRule.waitForIdle()

    composeTestRule.onNode(hasText("Now") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertIsDisplayed()
  }

  @Test
  fun appShell_tappingCollapsedActiveTabExpandsDockWithoutReselecting() {
    val reselects = mutableListOf<TopLevelTab>()
    lateinit var capturedNavState: dev.bongballe.semanticfilemanager.navigation.AppNavigationState
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState(startTab = TopLevelTab.Files)
      capturedNavState = navState
      LaunchedEffect(navState) {
        navState.reselectEvents.collect { reselects.add(it) }
      }
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = {},
        nowContent = { _, _ -> Text("Now Content") },
        filesContent = { innerPadding, _, filesModifier ->
          LazyColumn(
            modifier = filesModifier.testTag("filesScrollList"),
            contentPadding = innerPadding,
          ) {
            items(30) { index ->
              Text(
                text = "File row $index",
                modifier = Modifier
                  .fillMaxWidth()
                  .height(64.dp)
                  .padding(horizontal = 16.dp),
              )
            }
          }
        },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithTag("filesScrollList").performTouchInput { swipeUp() }
    composeTestRule.waitForIdle()

    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("Files").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNode(hasText("Now") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertIsDisplayed()
    assertThat(reselects).isEmpty()

    composeTestRule.onNode(hasText("Now") and isSelectable()).performClick()
    composeTestRule.waitForIdle()
    assertThat(capturedNavState.selectedTab).isEqualTo(TopLevelTab.Now)
  }

  @Test
  fun appShell_doesNotCollapseDockWhenContentCannotScroll() {
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState(startTab = TopLevelTab.Now)
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = {},
        nowContent = { _, nowModifier ->
          LazyColumn(modifier = nowModifier.testTag("shortList")) {
            items(2) { index ->
              Text(
                text = "Short row $index",
                modifier = Modifier
                  .fillMaxWidth()
                  .height(48.dp),
              )
            }
          }
        },
        filesContent = { _, _, _ -> Text("Files Content") },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithTag("shortList").performTouchInput { swipeUp() }
    composeTestRule.waitForIdle()

    composeTestRule.onNode(hasText("Now") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertIsDisplayed()
  }

  @Test
  fun appShell_collapsesAndExpandsWithChildPreScrollConsumer() {
    var consumedHeaderOffset by mutableFloatStateOf(0f)
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState(startTab = TopLevelTab.Files)
      val headerConnection = remember {
        object : NestedScrollConnection {
          private val headerLimitPx = 400f

          override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val previous = consumedHeaderOffset
            val updated = (previous + available.y).coerceIn(-headerLimitPx, 0f)
            consumedHeaderOffset = updated
            return Offset(x = 0f, y = updated - previous)
          }
        }
      }
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = {},
        nowContent = { _, _ -> Text("Now Content") },
        filesContent = { innerPadding, _, filesModifier ->
          Column(
            modifier = filesModifier
              .fillMaxSize()
              .nestedScroll(headerConnection),
          ) {
            LazyColumn(
              modifier = Modifier
                .fillMaxSize()
                .testTag("preScrollList"),
              contentPadding = innerPadding,
            ) {
              items(2) { index ->
                Text(
                  text = "Row $index",
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                )
              }
            }
          }
        },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithTag("preScrollList").performTouchInput {
      swipeUp(startY = centerY, endY = centerY - 220f)
    }
    composeTestRule.waitForIdle()

    assertThat(consumedHeaderOffset).isLessThan(0f)
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertDoesNotExist()
    composeTestRule.onNodeWithText("Search / Ask").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("Files").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Search / Ask").assertIsDisplayed()

    composeTestRule.onNodeWithTag("preScrollList").performTouchInput {
      swipeDown(startY = centerY, endY = centerY + 220f)
    }
    composeTestRule.waitForIdle()

    assertThat(consumedHeaderOffset).isEqualTo(0f)
    composeTestRule.onNode(hasText("Now") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNode(hasText("Files") and isSelectable()).assertIsDisplayed()
    composeTestRule.onNodeWithText("Search / Ask").assertIsDisplayed()
  }

  @Test
  fun appShell_searchSpotlightCalloutOpensSearchAndDismissesOnTapAndCollapse() {
    var commandClicks = 0
    var dismissClicks = 0
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState(startTab = TopLevelTab.Now)
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = { commandClicks++ },
        highlightCommandBar = true,
        showSearchCallout = true,
        onDismissSearchCallout = { dismissClicks++ },
        nowContent = { _, nowModifier ->
          LazyColumn(modifier = nowModifier.testTag("spotlightScrollList")) {
            items(30) { index ->
              Text(
                text = "Row $index",
                modifier = Modifier
                  .fillMaxWidth()
                  .height(64.dp)
                  .padding(horizontal = 16.dp),
              )
            }
          }
        },
        filesContent = { _, _, _ -> Text("Files Content") },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithText("Tap anytime to search").assertIsDisplayed().performClick()
    assertThat(dismissClicks).isEqualTo(1)
    assertThat(commandClicks).isEqualTo(1)

    composeTestRule.onNodeWithTag("spotlightScrollList").performTouchInput { swipeUp() }
    composeTestRule.waitForIdle()
    assertThat(dismissClicks).isEqualTo(2)
  }

  @Test
  fun appShell_searchCalloutDoesNotInflateScaffoldBottomPadding() {
    var showCallout by mutableStateOf(true)
    var bottomPaddingWithCallout: Dp? = null
    var bottomPaddingWithoutCallout: Dp? = null
    composeTestRule.setContentWithTheme {
      val navState = rememberAppNavigationState(startTab = TopLevelTab.Files)
      AppShell(
        navigationState = navState,
        onOpenCommandSearch = {},
        highlightCommandBar = true,
        showSearchCallout = showCallout,
        nowContent = { _, _ -> Text("Now Content") },
        filesContent = { innerPadding, _, _ ->
          if (showCallout) {
            bottomPaddingWithCallout = innerPadding.calculateBottomPadding()
          } else {
            bottomPaddingWithoutCallout = innerPadding.calculateBottomPadding()
          }
          Text("Files Content")
        },
        settingsContent = { _, _ -> Text("Settings Content") },
      )
    }

    composeTestRule.onNodeWithText("Tap anytime to search").assertIsDisplayed()
    composeTestRule.runOnIdle { showCallout = false }
    composeTestRule.waitForIdle()

    assertThat(bottomPaddingWithCallout).isNotNull()
    assertThat(bottomPaddingWithoutCallout).isEqualTo(bottomPaddingWithCallout)
  }
}
