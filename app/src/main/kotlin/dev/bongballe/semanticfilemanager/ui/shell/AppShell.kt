package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.metadata
import androidx.navigation3.ui.NavDisplay
import dev.bongballe.libs.design.SfmCommandBar
import dev.bongballe.libs.design.SfmCommandBarDefaults
import dev.bongballe.libs.design.SfmNestedScaffold
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.semanticfilemanager.R
import dev.bongballe.semanticfilemanager.navigation.AppNavigationState
import dev.bongballe.semanticfilemanager.navigation.AppRoute
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab
import kotlin.math.roundToInt

private class DockResetKeyHolder(
  var selectedTab: TopLevelTab,
  var currentRoute: AppRoute,
  var hideBottomChrome: Boolean,
)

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
  highlightCommandBar: Boolean = false,
  showSearchCallout: Boolean = false,
  onDismissSearchCallout: () -> Unit = {},
  dockScrollState: FloatingDockScrollState = rememberFloatingDockScrollState(
    enabled = navigationState.isTopLevelRoute && !hideBottomChrome,
  ),
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val fadeThroughSpec = (
    fadeIn(motion.defaultEffectsSpec()) +
      scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)
    ) togetherWith fadeOut(motion.fastEffectsSpec())

  val lastDockResetKey = remember {
    DockResetKeyHolder(
      selectedTab = navigationState.selectedTab,
      currentRoute = navigationState.currentRoute,
      hideBottomChrome = hideBottomChrome,
    )
  }
  SideEffect(navigationState.selectedTab, navigationState.currentRoute, hideBottomChrome) {
    if (
      lastDockResetKey.selectedTab != navigationState.selectedTab ||
      lastDockResetKey.currentRoute != navigationState.currentRoute ||
      lastDockResetKey.hideBottomChrome != hideBottomChrome
    ) {
      lastDockResetKey.selectedTab = navigationState.selectedTab
      lastDockResetKey.currentRoute = navigationState.currentRoute
      lastDockResetKey.hideBottomChrome = hideBottomChrome
      dockScrollState.expand()
    }
  }
  val latestOnDismissSearchCallout by rememberUpdatedState(onDismissSearchCallout)
  LaunchedEffect(dockScrollState.isCollapsed, showSearchCallout) {
    if (dockScrollState.isCollapsed && showSearchCallout) {
      latestOnDismissSearchCallout()
    }
  }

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
          onOpenCommandSearch = {
            if (showSearchCallout) onDismissSearchCallout()
            onOpenCommandSearch()
          },
          collapsed = dockScrollState.isCollapsed,
          onExpandDock = dockScrollState::expand,
          highlightCommandBar = highlightCommandBar,
          showSearchCallout = showSearchCallout && !dockScrollState.isCollapsed,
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
      modifier = Modifier
        .fillMaxSize()
        .nestedScroll(dockScrollState.nestedScrollConnection),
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
  collapsed: Boolean = false,
  onExpandDock: () -> Unit = {},
  highlightCommandBar: Boolean = false,
  showSearchCallout: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val surfaceColor = colors.surface
  val motion = MaterialTheme.motionScheme
  val density = LocalDensity.current
  val collapsedElevationPx = with(density) { 4.dp.toPx() }
  val expandedElevationPx = with(density) { 3.dp.toPx() }
  val dockTransition = updateTransition(targetState = collapsed, label = "floatingDockCollapse")
  val expandFraction = dockTransition.animateFloat(
    transitionSpec = { motion.defaultSpatialSpec() },
    label = "dockExpandFraction",
  ) { isCollapsed ->
    if (isCollapsed) 0f else 1f
  }
  val scrimAlpha = dockTransition.animateFloat(
    transitionSpec = { motion.defaultEffectsSpec() },
    label = "dockScrimAlpha",
  ) { isCollapsed ->
    if (isCollapsed) 0f else 0.92f
  }
  val dockElevationPx = dockTransition.animateFloat(
    transitionSpec = { motion.defaultEffectsSpec() },
    label = "dockElevation",
  ) { isCollapsed ->
    if (isCollapsed) collapsedElevationPx else expandedElevationPx
  }

  Layout(
    modifier = modifier.fillMaxWidth(),
    content = {
      Layout(
        modifier = Modifier
          .fillMaxWidth()
          .drawWithCache {
            val scrimBrush = Brush.verticalGradient(
              colors = listOf(Color.Transparent, surfaceColor),
            )
            onDrawBehind {
              val alpha = scrimAlpha.value
              if (alpha > 0.001f) {
                drawRect(brush = scrimBrush, alpha = alpha.coerceIn(0f, 1f))
              }
            }
          }
          .navigationBarsPadding()
          .padding(horizontal = 16.dp)
          .padding(top = 8.dp, bottom = 12.dp),
        content = {
          AppBottomBar(
            selectedTab = selectedTab,
            onSelectTab = onSelectTab,
            collapsed = collapsed,
            shadowElevation = 0.dp,
            onExpand = onExpandDock,
            modifier = Modifier.graphicsLayer {
              shadowElevation = dockElevationPx.value
              shape = CircleShape
              clip = false
            },
          )
          FloatingCommandBar(
            onClick = onOpenCommandSearch,
            collapsed = collapsed,
            shadowElevation = 0.dp,
            highlighted = highlightCommandBar,
            modifier = Modifier.graphicsLayer {
              shadowElevation = dockElevationPx.value
              shape = CircleShape
              clip = false
            },
          )
        },
      ) { measurables, constraints ->
        val collapsedSizePx = SfmCommandBarDefaults.Height.roundToPx()
        val gapPx = 10.dp.roundToPx()
        val tabsMaxWidth = if (constraints.hasBoundedWidth) {
          (constraints.maxWidth - collapsedSizePx - gapPx).coerceAtLeast(collapsedSizePx)
        } else {
          constraints.maxWidth
        }
        val tabsPlaceable = measurables[0].measure(
          constraints.copy(minWidth = 0, maxWidth = tabsMaxWidth),
        )
        val totalWidth = if (constraints.hasBoundedWidth) {
          constraints.maxWidth
        } else {
          tabsPlaceable.width + gapPx + collapsedSizePx
        }
        val maxSearchWidth = (totalWidth - tabsPlaceable.width - gapPx).coerceAtLeast(collapsedSizePx)
        val fraction = expandFraction.value.coerceIn(0f, 1f)
        val searchWidth = (collapsedSizePx + (maxSearchWidth - collapsedSizePx) * fraction).roundToInt()
        val searchPlaceable = measurables[1].measure(
          Constraints(
            minWidth = searchWidth,
            maxWidth = searchWidth,
            minHeight = 0,
            maxHeight = constraints.maxHeight,
          ),
        )
        val layoutHeight = maxOf(tabsPlaceable.height, searchPlaceable.height)
        layout(totalWidth, layoutHeight) {
          tabsPlaceable.placeRelative(
            x = 0,
            y = (layoutHeight - tabsPlaceable.height) / 2,
          )
          searchPlaceable.placeRelative(
            x = totalWidth - searchPlaceable.width,
            y = (layoutHeight - searchPlaceable.height) / 2,
          )
        }
      }

      AnimatedVisibility(
        visible = showSearchCallout,
        enter = fadeIn(motion.defaultEffectsSpec()) +
          slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
        exit = fadeOut(motion.fastEffectsSpec()),
        label = "searchCalloutVisibility",
      ) {
        Surface(
          onClick = onOpenCommandSearch,
          shape = CircleShape,
          color = colors.primary,
          contentColor = colors.onPrimary,
          shadowElevation = 4.dp,
        ) {
          Text(
            text = "Tap anytime to search",
            style = MaterialTheme.typography.labelMediumEmphasized,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
          )
        }
      }
    },
  ) { measurables, constraints ->
    val dockPlaceable = measurables[0].measure(constraints)
    val calloutPlaceable = measurables.getOrNull(1)?.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val endInsetPx = 16.dp.roundToPx()
    layout(dockPlaceable.width, dockPlaceable.height) {
      dockPlaceable.placeRelative(x = 0, y = 0)
      if (calloutPlaceable != null) {
        calloutPlaceable.placeRelative(
          x = (dockPlaceable.width - calloutPlaceable.width - endInsetPx).coerceAtLeast(0),
          y = -calloutPlaceable.height,
        )
      }
    }
  }
}

@Composable
fun FloatingCommandBar(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  collapsed: Boolean = false,
  shadowElevation: Dp = 3.dp,
  highlighted: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val spotlightScale = remember { Animatable(1f) }
  LaunchedEffect(highlighted) {
    if (highlighted) {
      spotlightScale.snapTo(0.95f)
      spotlightScale.animateTo(1f, motion.defaultSpatialSpec())
    }
  }
  val containerColor = if (highlighted) colors.primaryContainer else colors.surfaceContainerLowest
  val contentColor = if (highlighted) colors.onPrimaryContainer else colors.onSurfaceVariant
  val border = if (highlighted) {
    BorderStroke(1.5.dp, colors.primary)
  } else {
    BorderStroke(1.dp, colors.outlineVariant)
  }

  SfmCommandBar(
    onClick = onClick,
    modifier = modifier.graphicsLayer {
      scaleX = spotlightScale.value
      scaleY = spotlightScale.value
    },
    expanded = !collapsed,
    contentPadding = PaddingValues(horizontal = 14.dp),
    horizontalSpacing = 8.dp,
    shadowElevation = shadowElevation,
    containerColor = containerColor,
    contentColor = contentColor,
    border = border,
    leadingContent = { SfmCommandBarDefaults.SearchIcon(modifier = Modifier.size(20.dp)) },
    trailingContent = { SfmCommandBarDefaults.SparkleIcon(modifier = Modifier.size(18.dp)) },
    collapsedContent = {
      SfmCommandBarDefaults.SearchSparkleIcon(contentDescription = "Search / Ask")
    },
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
  collapsed: Boolean = false,
  shadowElevation: Dp = 3.dp,
  onExpand: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val collapseTransition = updateTransition(targetState = collapsed, label = "appBottomBarCollapse")
  val tabHorizontalPadding = collapseTransition.animateDp(
    transitionSpec = { motion.defaultSpatialSpec() },
    label = "tabHorizontalPadding",
  ) { isCollapsed ->
    if (isCollapsed) 13.dp else 14.dp
  }
  val tabIconSize = collapseTransition.animateDp(
    transitionSpec = { motion.defaultSpatialSpec() },
    label = "tabIconSize",
  ) { isCollapsed ->
    if (isCollapsed) 22.dp else 20.dp
  }

  Surface(
    modifier = modifier.height(SfmCommandBarDefaults.Height),
    shape = CircleShape,
    color = colors.surfaceContainerLowest,
    contentColor = colors.onSurface,
    border = BorderStroke(1.dp, colors.outlineVariant),
    shadowElevation = shadowElevation,
  ) {
    Row(
      modifier = Modifier
        .padding(4.dp)
        .then(if (!collapsed) Modifier.selectableGroup() else Modifier),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TopLevelTab.entries.forEachIndexed { index, tab ->
        val isSelected = tab == selectedTab
        val label = when (tab) {
          TopLevelTab.Now -> "Now"
          TopLevelTab.Files -> "Files"
        }
        if (index > 0) {
          AnimatedVisibility(
            visible = !collapsed,
            enter = expandHorizontally(motion.defaultSpatialSpec(), expandFrom = Alignment.Start),
            exit = shrinkHorizontally(motion.defaultSpatialSpec(), shrinkTowards = Alignment.Start),
            label = "tabGapVisibility",
          ) {
            Spacer(modifier = Modifier.width(2.dp))
          }
        }
        AnimatedVisibility(
          visible = !collapsed || isSelected,
          enter = fadeIn(motion.defaultEffectsSpec()) +
            expandHorizontally(motion.defaultSpatialSpec(), expandFrom = Alignment.Start),
          exit = fadeOut(motion.fastEffectsSpec()) +
            shrinkHorizontally(motion.defaultSpatialSpec(), shrinkTowards = Alignment.Start),
          label = "tabVisibility",
        ) {
          val indicatorColor = rememberLazyAnimatedColor(
            targetValue = if (isSelected) colors.secondaryContainer else Color.Transparent,
            animationSpec = motion.fastEffectsSpec(),
          )
          val contentColor = rememberLazyAnimatedColor(
            targetValue = if (isSelected) colors.onSecondaryContainer else colors.onSurfaceVariant,
            animationSpec = motion.fastEffectsSpec(),
          )
          val interactionModifier = if (collapsed) {
            Modifier.clickable(
              onClickLabel = "Expand navigation",
              role = Role.Button,
              onClick = onExpand,
            )
          } else {
            Modifier.selectable(
              selected = isSelected,
              onClick = { onSelectTab(tab) },
              role = Role.Tab,
            )
          }
          CompositionLocalProvider(LocalContentColor provides contentColor.value) {
            Row(
              modifier = Modifier
                .fillMaxHeight()
                .clip(CircleShape)
                .drawBehind { drawRect(color = indicatorColor.value) }
                .then(interactionModifier)
                .layout { measurable, constraints ->
                  val padPx = tabHorizontalPadding.value.roundToPx().coerceAtLeast(0)
                  val placeable = measurable.measure(constraints.offset(horizontal = -padPx * 2))
                  val width = constraints.constrainWidth(placeable.width + padPx * 2)
                  layout(width, placeable.height) {
                    placeable.placeRelative(x = padPx, y = 0)
                  }
                },
              verticalAlignment = Alignment.CenterVertically,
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
                  modifier = Modifier.layout { measurable, constraints ->
                    val sizePx = tabIconSize.value.roundToPx().coerceAtLeast(0)
                    val fixedW = constraints.constrainWidth(sizePx)
                    val fixedH = constraints.constrainHeight(sizePx)
                    val placeable = measurable.measure(Constraints.fixed(fixedW, fixedH))
                    layout(placeable.width, placeable.height) {
                      placeable.placeRelative(0, 0)
                    }
                  },
                )
              }
              AnimatedVisibility(
                visible = !collapsed,
                enter = fadeIn(motion.defaultEffectsSpec()) +
                  expandHorizontally(motion.defaultSpatialSpec(), expandFrom = Alignment.Start),
                exit = fadeOut(motion.fastEffectsSpec()) +
                  shrinkHorizontally(motion.defaultSpatialSpec(), shrinkTowards = Alignment.Start),
                label = "tabLabelVisibility",
              ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(
                    text = label,
                    style = if (isSelected) {
                      MaterialTheme.typography.labelLargeEmphasized
                    } else {
                      MaterialTheme.typography.labelLarge
                    },
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }
            }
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
