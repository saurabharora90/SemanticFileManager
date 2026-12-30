package dev.bongballe.semanticfilemanager.navigation

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class AppNavigationStateTest {

  @Test
  fun switchingTabs_preservesSeparateBackStacksAndExitsThroughStartTab() {
    val state = AppNavigationState(startTab = TopLevelTab.Now)

    assertThat(state.selectedTab).isEqualTo(TopLevelTab.Now)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Now)
    assertThat(state.isTopLevelRoute).isTrue()

    state.selectTab(TopLevelTab.Files)
    state.navigate(AppRoute.Settings)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Settings)
    assertThat(state.isTopLevelRoute).isFalse()
    assertThat(state.backStackFor(TopLevelTab.Files)).containsExactly(AppRoute.Files, AppRoute.Settings).inOrder()
    assertThat(state.backStackFor(TopLevelTab.Now)).containsExactly(AppRoute.Now)

    // Switching away preserves Files stack including Settings.
    state.selectTab(TopLevelTab.Now)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Now)
    assertThat(state.isTopLevelRoute).isTrue()

    state.selectTab(TopLevelTab.Files)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Settings)

    // Back pops Settings -> Files root -> Now root -> false.
    assertThat(state.goBack()).isTrue()
    assertThat(state.currentRoute).isEqualTo(AppRoute.Files)
    assertThat(state.isTopLevelRoute).isTrue()

    assertThat(state.goBack()).isTrue()
    assertThat(state.selectedTab).isEqualTo(TopLevelTab.Now)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Now)

    assertThat(state.goBack()).isFalse()
  }

  @Test
  fun reselectingActiveTab_popsSubRoutesToTabRoot() {
    val state = AppNavigationState(startTab = TopLevelTab.Now)
    state.navigate(AppRoute.Settings)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Settings)

    // Duplicate push to same top route is ignored.
    state.navigate(AppRoute.Settings)
    assertThat(state.backStackFor(TopLevelTab.Now)).containsExactly(AppRoute.Now, AppRoute.Settings).inOrder()

    state.selectTab(TopLevelTab.Now)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Now)
    assertThat(state.backStackFor(TopLevelTab.Now)).containsExactly(AppRoute.Now)
  }

  @Test
  fun snapshotRoundTrip_restoresSelectedTabAndStacks() {
    val original = AppNavigationState(startTab = TopLevelTab.Now)
    original.selectTab(TopLevelTab.Files)
    original.navigate(AppRoute.Settings)

    val encoded = Json.encodeToString(original.snapshot())
    val decoded = Json.decodeFromString<AppNavigationSnapshot>(encoded)
    val restored = AppNavigationState(
      startTab = TopLevelTab.Now,
      initialSelectedTab = decoded.selectedTab,
      initialNowStack = decoded.nowStack,
      initialFilesStack = decoded.filesStack,
    )

    assertThat(restored.selectedTab).isEqualTo(TopLevelTab.Files)
    assertThat(restored.backStackFor(TopLevelTab.Now)).containsExactly(AppRoute.Now)
    assertThat(restored.backStackFor(TopLevelTab.Files)).containsExactly(AppRoute.Files, AppRoute.Settings).inOrder()
  }

  @Test
  fun openFilesRoot_switchesToFilesAndPopsSubRoutes() {
    val state = AppNavigationState(startTab = TopLevelTab.Now)
    state.selectTab(TopLevelTab.Files)
    state.navigate(AppRoute.Settings)
    state.selectTab(TopLevelTab.Now)

    assertThat(state.selectedTab).isEqualTo(TopLevelTab.Now)
    assertThat(state.backStackFor(TopLevelTab.Files)).containsExactly(AppRoute.Files, AppRoute.Settings).inOrder()

    state.openFilesRoot()
    assertThat(state.selectedTab).isEqualTo(TopLevelTab.Files)
    assertThat(state.currentRoute).isEqualTo(AppRoute.Files)
    assertThat(state.backStackFor(TopLevelTab.Files)).containsExactly(AppRoute.Files)
  }

  @Test
  fun deepLinkHelpers_routeToNowRootAndFocusedCleanup() {
    val state = AppNavigationState(startTab = TopLevelTab.Now)
    state.selectTab(TopLevelTab.Files)
    state.navigate(AppRoute.Settings)

    state.openCleanup(focusInsightId = "dup:abc")
    assertThat(state.selectedTab).isEqualTo(TopLevelTab.Now)
    assertThat(state.backStackFor(TopLevelTab.Now))
      .containsExactly(AppRoute.Now, AppRoute.Cleanup(focusInsightId = "dup:abc"))
      .inOrder()

    state.openNowRoot()
    assertThat(state.selectedTab).isEqualTo(TopLevelTab.Now)
    assertThat(state.backStackFor(TopLevelTab.Now)).containsExactly(AppRoute.Now)
  }
}
