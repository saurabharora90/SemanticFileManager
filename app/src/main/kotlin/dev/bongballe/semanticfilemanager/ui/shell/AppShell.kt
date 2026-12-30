package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.metadata
import androidx.navigation3.ui.NavDisplay
import dev.bongballe.libs.design.SfmCommandBar
import dev.bongballe.libs.design.SfmCommandBarDefaults
import dev.bongballe.libs.design.SfmNestedScaffold
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.semanticfilemanager.R
import dev.bongballe.semanticfilemanager.navigation.AppNavigationState
import dev.bongballe.semanticfilemanager.navigation.AppRoute
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab

@Composable
fun AppShell(
  navigationState: AppNavigationState,
  onOpenCommandSearch: () -> Unit,
  nowContent: @Composable (() -> Unit, Modifier) -> Unit,
  filesContent: @Composable (PaddingValues, () -> Unit, Modifier) -> Unit,
  settingsContent: @Composable (() -> Unit, Modifier) -> Unit,
  modifier: Modifier = Modifier,
  cleanupContent: @Composable (String?, () -> Unit, Modifier) -> Unit = { _, _, _ -> },
  hideBottomChrome: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val fadeThroughSpec = (
    fadeIn(motion.defaultEffectsSpec()) +
      scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)
    ) togetherWith fadeOut(motion.fastEffectsSpec())

  SfmNestedScaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = colors.surface,
    contentColor = colors.onSurface,
    bottomBar = {
      AnimatedVisibility(
        visible = navigationState.isTopLevelRoute && !hideBottomChrome,
        enter = fadeIn(motion.defaultEffectsSpec()) +
          slideInVertically(motion.defaultSpatialSpec()) { it } +
          expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Top),
        exit = fadeOut(motion.fastEffectsSpec()) +
          slideOutVertically(motion.fastSpatialSpec()) { it } +
          shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Top),
        label = "bottomChromeVisibility",
      ) {
        FloatingAppDock(
          selectedTab = navigationState.selectedTab,
          onSelectTab = navigationState::selectTab,
          onOpenCommandSearch = onOpenCommandSearch,
        )
      }
    },
  ) { innerPadding ->
    val detailTransitionMetadata = metadata {
      put(NavDisplay.TransitionKey) {
        (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { it / 5 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { -it / 10 }
          )
      }
      put(NavDisplay.PopTransitionKey) {
        (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { -it / 10 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { it / 5 }
          )
      }
      put(NavDisplay.PredictivePopTransitionKey) {
        (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { -it / 10 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { it / 5 }
          )
      }
    }
    val contentProvider = entryProvider<AppRoute> {
      entry<AppRoute.Now> {
        nowContent(
          { navigationState.navigate(AppRoute.Settings) },
          Modifier.fillMaxSize(),
        )
      }
      entry<AppRoute.Files> {
        filesContent(
          innerPadding,
          { navigationState.navigate(AppRoute.Settings) },
          Modifier
            .fillMaxSize()
            .consumeWindowInsets(innerPadding),
        )
      }
      entry<AppRoute.Settings>(metadata = detailTransitionMetadata) {
        settingsContent(
          { navigationState.goBack() },
          Modifier.fillMaxSize(),
        )
      }
      entry<AppRoute.Cleanup>(metadata = detailTransitionMetadata) { route ->
        cleanupContent(
          route.focusInsightId,
          { navigationState.goBack() },
          Modifier.fillMaxSize(),
        )
      }
    }

    NavDisplay(
      entries = navigationState.toDecoratedEntries(contentProvider),
      onBack = { navigationState.goBack() },
      transitionSpec = { fadeThroughSpec },
      popTransitionSpec = { fadeThroughSpec },
      predictivePopTransitionSpec = { fadeThroughSpec },
    )
  }
}

@Composable
private fun FloatingAppDock(
  selectedTab: TopLevelTab,
  onSelectTab: (TopLevelTab) -> Unit,
  onOpenCommandSearch: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val surfaceColor = MaterialTheme.colorScheme.surface
  Row(
    modifier = modifier
      .fillMaxWidth()
      .background(
        brush = Brush.verticalGradient(
          colors = listOf(Color.Transparent, surfaceColor.copy(alpha = 0.92f)),
        ),
      )
      .navigationBarsPadding()
      .padding(horizontal = 16.dp)
      .padding(top = 8.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    AppBottomBar(
      selectedTab = selectedTab,
      onSelectTab = onSelectTab,
    )
    FloatingCommandBar(
      onClick = onOpenCommandSearch,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
fun FloatingCommandBar(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SfmCommandBar(
    onClick = onClick,
    modifier = modifier,
    contentPadding = PaddingValues(horizontal = 14.dp),
    horizontalSpacing = 8.dp,
    shadowElevation = 3.dp,
    leadingContent = { SfmCommandBarDefaults.SearchIcon(modifier = Modifier.size(20.dp)) },
    trailingContent = { SfmCommandBarDefaults.SparkleIcon(modifier = Modifier.size(18.dp)) },
  ) {
    SfmCommandBarDefaults.Placeholder(
      text = "Search / Ask",
      style = MaterialTheme.typography.labelLarge,
    )
  }
}

@Composable
fun AppBottomBar(
  selectedTab: TopLevelTab,
  onSelectTab: (TopLevelTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme

  Surface(
    modifier = modifier.height(56.dp),
    shape = CircleShape,
    color = colors.surfaceContainerLowest,
    contentColor = colors.onSurface,
    border = BorderStroke(1.dp, colors.outlineVariant),
    shadowElevation = 3.dp,
  ) {
    Row(
      modifier = Modifier
        .padding(4.dp)
        .selectableGroup(),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TopLevelTab.entries.forEach { tab ->
        val isSelected = tab == selectedTab
        val label = when (tab) {
          TopLevelTab.Now -> "Now"
          TopLevelTab.Files -> "Files"
        }
        val indicatorColor = animateColorAsState(
          targetValue = if (isSelected) colors.secondaryContainer else Color.Transparent,
          animationSpec = motion.fastEffectsSpec(),
          label = "tabIndicatorColor",
        )
        val contentColor by animateColorAsState(
          targetValue = if (isSelected) colors.onSecondaryContainer else colors.onSurfaceVariant,
          animationSpec = motion.fastEffectsSpec(),
          label = "tabContentColor",
        )
        CompositionLocalProvider(LocalContentColor provides contentColor) {
          Row(
            modifier = Modifier
              .fillMaxHeight()
              .clip(CircleShape)
              .drawBehind { drawRect(color = indicatorColor.value) }
              .selectable(
                selected = isSelected,
                onClick = { onSelectTab(tab) },
                role = Role.Tab,
              )
              .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Crossfade(
              targetState = isSelected,
              animationSpec = motion.fastEffectsSpec(),
              label = "tabIcon",
            ) { selected ->
              val iconRes = when (tab) {
                TopLevelTab.Now -> if (selected) R.drawable.ic_now_filled else R.drawable.ic_now_outlined
                TopLevelTab.Files -> if (selected) R.drawable.ic_folder else R.drawable.ic_folder_outlined
              }
              Icon(
                painter = painterResource(id = iconRes),
                contentDescription = label,
                modifier = Modifier.size(20.dp),
              )
            }
            Text(
              text = label,
              style = if (isSelected) {
                MaterialTheme.typography.labelLargeEmphasized
              } else {
                MaterialTheme.typography.labelLarge
              },
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun TopLevelHeader(
  title: String,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SfmTopBar(
    modifier = modifier,
    title = { SfmTopBarDefaults.Title(title) },
    actions = {
      SfmTopBarDefaults.ActionPill {
        SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
      }
    },
  )
}
