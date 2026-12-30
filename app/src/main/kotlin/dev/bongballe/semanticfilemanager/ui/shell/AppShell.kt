package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import dev.bongballe.libs.design.SfmOutlinedButton
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.semanticfilemanager.R
import dev.bongballe.semanticfilemanager.navigation.AppNavigationState
import dev.bongballe.semanticfilemanager.navigation.AppRoute
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab

@Composable
fun AppShell(
  navigationState: AppNavigationState,
  indexProgress: IndexProgress,
  onOpenCommandSearch: () -> Unit,
  filesContent: @Composable (PaddingValues, () -> Unit, Modifier) -> Unit,
  settingsContent: @Composable (() -> Unit, Modifier) -> Unit,
  modifier: Modifier = Modifier,
  cleanupContent: @Composable (String?, () -> Unit, Modifier) -> Unit = { _, _, _ -> },
  onScanPhotosNow: () -> Unit = {},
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
        NowTabContent(
          indexProgress = indexProgress,
          contentPadding = innerPadding,
          onOpenSettings = { navigationState.navigate(AppRoute.Settings) },
          onScanPhotosNow = onScanPhotosNow,
          modifier = Modifier
            .fillMaxSize()
            .consumeWindowInsets(innerPadding),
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

@Composable
internal fun NowTabContent(
  indexProgress: IndexProgress,
  contentPadding: PaddingValues,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
  onScanPhotosNow: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item {
      TopLevelHeader(
        title = "Now",
        onOpenSettings = onOpenSettings,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
      )
    }
    item {
      IndexStatusCard(
        indexProgress = indexProgress,
        onScanPhotosNow = onScanPhotosNow,
        modifier = Modifier.padding(horizontal = 16.dp),
      )
    }
    item {
      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "Heads-Up Insights",
            style = typography.titleMediumEmphasized,
          )
          Text(
            text = "Upcoming deadlines, duplicate cleanup cards, and pinned dossiers will appear here " +
              "as your local index fills in.",
            style = typography.bodyMedium,
            color = colors.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun IndexStatusCard(
  indexProgress: IndexProgress,
  onScanPhotosNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val isError = indexProgress is IndexProgress.Failed
  val targetContainerColor = when {
    isError -> colors.errorContainer
    indexProgress is IndexProgress.Completed -> colors.primaryContainer
    else -> colors.secondaryContainer
  }
  val targetContentColor = when {
    isError -> colors.onErrorContainer
    indexProgress is IndexProgress.Completed -> colors.onPrimaryContainer
    else -> colors.onSecondaryContainer
  }
  val containerColor by animateColorAsState(
    targetValue = targetContainerColor,
    animationSpec = motion.defaultEffectsSpec(),
    label = "indexStatusContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue = targetContentColor,
    animationSpec = motion.defaultEffectsSpec(),
    label = "indexStatusContentColor",
  )

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = containerColor,
    contentColor = contentColor,
  ) {
    AnimatedContent(
      targetState = indexProgress,
      contentKey = ::indexProgressBranchKey,
      transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
      label = "indexStatusContent",
    ) { progress ->
      Column(
        modifier = Modifier
          .animateContentSize(motion.defaultSpatialSpec())
          .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        when (progress) {
          is IndexProgress.Idle -> {
            Text(text = "Local index ready", style = typography.titleLargeEmphasized)
            Text(
              text = "New documents and screenshots are scanned automatically on-device.",
              style = typography.bodyMedium,
            )
          }
          is IndexProgress.Scanning -> {
            Text(text = "Scanning storage", style = typography.titleLargeEmphasized)
            Text(
              text = "${progress.discoveredCount} files discovered so far.",
              style = typography.bodyMedium,
            )
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth(),
              color = contentColor,
              trackColor = contentColor.copy(alpha = 0.2f),
            )
          }
          is IndexProgress.Indexing -> {
            val title = if (progress.isFullMediaPass) {
              "Indexing photos & documents"
            } else {
              "Indexing local documents"
            }
            Text(text = title, style = typography.titleLargeEmphasized)
            val fileLabel = progress.currentDocumentName?.let { " ($it)" }.orEmpty()
            Text(
              text = "${progress.processedCount} of ${progress.totalCount}$fileLabel",
              style = typography.bodyMedium,
            )
            val animatedFraction by animateFloatAsState(
              targetValue = progress.fraction,
              animationSpec = motion.defaultEffectsSpec(),
              label = "indexProgressFraction",
            )
            LinearProgressIndicator(
              progress = { animatedFraction },
              modifier = Modifier.fillMaxWidth(),
              color = contentColor,
              trackColor = contentColor.copy(alpha = 0.2f),
            )
          }
          is IndexProgress.Completed -> {
            val hasDeferredWork = progress.deferredCameraCount > 0 || progress.pendingOcrModelCount > 0
            val title = if (hasDeferredWork) "Documents up to date" else "Index up to date"
            Text(text = title, style = typography.titleLargeEmphasized)
            Text(
              text = "${progress.indexedCount} indexed · ${progress.skippedCount} unchanged",
              style = typography.bodyMedium,
            )
            if (hasDeferredWork) {
              val detailParts = buildList {
                if (progress.deferredCameraCount > 0) {
                  val noun = if (progress.deferredCameraCount == 1) "photo" else "photos"
                  add(
                    "${progress.deferredCameraCount} camera $noun queued to scan while charging and idle.",
                  )
                }
                if (progress.pendingOcrModelCount > 0) {
                  val noun = if (progress.pendingOcrModelCount == 1) "file" else "files"
                  add(
                    "${progress.pendingOcrModelCount} $noun waiting for an on-device OCR model download.",
                  )
                }
              }
              Text(
                text = detailParts.joinToString(" "),
                style = typography.bodyMedium,
              )
              if (progress.deferredCameraCount > 0) {
                Spacer(modifier = Modifier.height(2.dp))
                SfmOutlinedButton(
                  onClick = onScanPhotosNow,
                  contentColor = contentColor,
                ) {
                  Text(
                    text = "Scan photos now",
                    style = typography.labelLargeEmphasized,
                  )
                }
              }
            }
          }
          is IndexProgress.Failed -> {
            Text(text = "Indexing paused", style = typography.titleLargeEmphasized)
            Text(text = progress.message, style = typography.bodyMedium)
          }
        }
      }
    }
  }
}

private fun indexProgressBranchKey(progress: IndexProgress): String = when (progress) {
  IndexProgress.Idle -> "idle"
  is IndexProgress.Scanning -> "scanning"
  is IndexProgress.Indexing -> "indexing"
  is IndexProgress.Completed -> "completed"
  is IndexProgress.Failed -> "failed"
}
