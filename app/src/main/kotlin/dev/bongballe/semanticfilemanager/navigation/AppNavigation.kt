package dev.bongballe.semanticfilemanager.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.logcat

@Serializable
sealed interface AppRoute : NavKey {
  @Serializable data object Now : AppRoute

  @Serializable data object Files : AppRoute

  @Serializable data object Settings : AppRoute

  @Serializable data class Cleanup(val focusInsightId: String? = null) : AppRoute
}

val AppRoute.logName: String
  get() = when (this) {
    AppRoute.Now -> "Now"
    AppRoute.Files -> "Files"
    AppRoute.Settings -> "Settings"
    is AppRoute.Cleanup -> "Cleanup"
  }

@Serializable
enum class TopLevelTab(val rootRoute: AppRoute) {
  Now(AppRoute.Now),
  Files(AppRoute.Files),
}

@Serializable
internal data class AppNavigationSnapshot(
  val selectedTab: TopLevelTab,
  val nowStack: List<AppRoute>,
  val filesStack: List<AppRoute>,
)

@Stable
class AppNavigationState(
  private val startTab: TopLevelTab = TopLevelTab.Now,
  initialSelectedTab: TopLevelTab = startTab,
  initialNowStack: List<AppRoute> = listOf(AppRoute.Now),
  initialFilesStack: List<AppRoute> = listOf(AppRoute.Files),
) {
  var selectedTab: TopLevelTab by mutableStateOf(initialSelectedTab)
    private set

  private val backStacks: Map<TopLevelTab, SnapshotStateList<AppRoute>> = mapOf(
    TopLevelTab.Now to mutableStateListOf<AppRoute>().apply {
      addAll(initialNowStack.ifEmpty { listOf(AppRoute.Now) })
    },
    TopLevelTab.Files to mutableStateListOf<AppRoute>().apply {
      addAll(initialFilesStack.ifEmpty { listOf(AppRoute.Files) })
    },
  )

  private val _reselectEvents = MutableSharedFlow<TopLevelTab>(extraBufferCapacity = 1)
  val reselectEvents: Flow<TopLevelTab> = _reselectEvents.asSharedFlow()

  val currentRoute: AppRoute
    get() = activeStack().last()

  val isTopLevelRoute: Boolean
    get() = currentRoute == AppRoute.Now || currentRoute == AppRoute.Files

  fun backStackFor(tab: TopLevelTab): List<AppRoute> =
    checkNotNull(backStacks[tab]) { "Missing back stack for $tab" }.toList()

  fun selectTab(tab: TopLevelTab) {
    if (tab == selectedTab) {
      val stack = activeStack()
      while (stack.size > 1) {
        stack.removeAt(stack.lastIndex)
      }
      logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation reselectTab: $tab" }
      _reselectEvents.tryEmit(tab)
    } else {
      logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation selectTab: $selectedTab -> $tab" }
      selectedTab = tab
    }
  }

  fun navigate(route: AppRoute) {
    val matchingTab = TopLevelTab.entries.firstOrNull { it.rootRoute == route }
    if (matchingTab != null) {
      selectTab(matchingTab)
      return
    }
    val stack = activeStack()
    if (stack.lastOrNull() != route) {
      logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation navigate: ${route.logName}" }
      stack.add(route)
    }
  }

  fun openFilesRoot() {
    selectedTab = TopLevelTab.Files
    val filesStack = checkNotNull(backStacks[TopLevelTab.Files]) { "Missing back stack for Files" }
    while (filesStack.size > 1) {
      filesStack.removeAt(filesStack.lastIndex)
    }
    logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation openFilesRoot" }
  }

  fun openNowRoot() {
    selectedTab = TopLevelTab.Now
    val nowStack = checkNotNull(backStacks[TopLevelTab.Now]) { "Missing back stack for Now" }
    while (nowStack.size > 1) {
      nowStack.removeAt(nowStack.lastIndex)
    }
    logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation openNowRoot" }
  }

  fun openCleanup(focusInsightId: String? = null) {
    selectedTab = TopLevelTab.Now
    val nowStack = checkNotNull(backStacks[TopLevelTab.Now]) { "Missing back stack for Now" }
    while (nowStack.size > 1) {
      nowStack.removeAt(nowStack.lastIndex)
    }
    nowStack.add(AppRoute.Cleanup(focusInsightId = focusInsightId))
    logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation openCleanup: hasFocus=${focusInsightId != null}" }
  }

  fun goBack(): Boolean {
    val stack = activeStack()
    if (stack.size > 1) {
      val popped = stack.removeAt(stack.lastIndex)
      logcat(LogPriority.DEBUG, tag = LOG_TAG) {
        "Navigation goBack: popped=${popped.logName}, current=${stack.last().logName}"
      }
      return true
    }
    if (selectedTab != startTab) {
      logcat(LogPriority.DEBUG, tag = LOG_TAG) { "Navigation goBack: switching tab $selectedTab -> $startTab" }
      selectedTab = startTab
      return true
    }
    return false
  }

  internal fun snapshot(): AppNavigationSnapshot = AppNavigationSnapshot(
    selectedTab = selectedTab,
    nowStack = backStackFor(TopLevelTab.Now),
    filesStack = backStackFor(TopLevelTab.Files),
  )

  @Composable
  fun toDecoratedEntries(
    entryProvider: (AppRoute) -> NavEntry<AppRoute>,
  ): List<NavEntry<AppRoute>> {
    val decoratedEntries = backStacks.mapValues { (_, stack) ->
      val decorators = listOf(
        rememberSaveableStateHolderNavEntryDecorator<AppRoute>(),
        rememberViewModelStoreNavEntryDecorator<AppRoute>(),
      )
      rememberDecoratedNavEntries(
        backStack = stack,
        entryDecorators = decorators,
        entryProvider = entryProvider,
      )
    }
    val tabsInUse = if (selectedTab == startTab) listOf(startTab) else listOf(startTab, selectedTab)
    return tabsInUse.flatMap { tab -> decoratedEntries[tab].orEmpty() }
  }

  private fun activeStack(): SnapshotStateList<AppRoute> =
    checkNotNull(backStacks[selectedTab]) { "Missing back stack for $selectedTab" }

  companion object {
    private const val LOG_TAG = "AppNavigation"

    internal fun saver(startTab: TopLevelTab): Saver<AppNavigationState, String> = Saver(
      save = { state -> Json.encodeToString(state.snapshot()) },
      restore = { encoded ->
        val snapshot = Json.decodeFromString<AppNavigationSnapshot>(encoded)
        AppNavigationState(
          startTab = startTab,
          initialSelectedTab = snapshot.selectedTab,
          initialNowStack = snapshot.nowStack,
          initialFilesStack = snapshot.filesStack,
        )
      },
    )
  }
}

@Composable
fun rememberAppNavigationState(
  startTab: TopLevelTab = TopLevelTab.Now,
): AppNavigationState = rememberSaveable(startTab, saver = AppNavigationState.saver(startTab)) {
  AppNavigationState(startTab = startTab)
}
