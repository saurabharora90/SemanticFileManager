package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import dev.bongballe.semanticfilemanager.R
import dev.bongballe.semanticfilemanager.navigation.AppNavigationState
import dev.bongballe.semanticfilemanager.navigation.AppRoute
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab
import dev.bongballe.semanticfilemanager.navigation.rememberAppNavigationState

@Composable
fun AppShell(
  navigationState: AppNavigationState,
  indexProgress: IndexProgress,
  isOfflineVerified: Boolean,
  onOpenCommandSearch: () -> Unit,
  onInspectPermissions: () -> Unit,
  filesContent: @Composable (Modifier) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = colors.surface,
    contentColor = colors.onSurface,
    bottomBar = {
      if (navigationState.isTopLevelRoute) {
        Column(modifier = Modifier.fillMaxWidth()) {
          FloatingCommandBar(
            onClick = onOpenCommandSearch,
            modifier = Modifier
              .padding(horizontal = 16.dp)
              .padding(top = 8.dp, bottom = 12.dp),
          )
          AppBottomBar(
            selectedTab = navigationState.selectedTab,
            onSelectTab = navigationState::selectTab,
          )
        }
      }
    },
  ) { innerPadding ->
    val contentProvider = entryProvider<AppRoute> {
      entry<AppRoute.Now> {
        NowTabContent(
          indexProgress = indexProgress,
          contentPadding = innerPadding,
          onOpenSettings = { navigationState.navigate(AppRoute.Settings) },
          modifier = Modifier
            .fillMaxSize()
            .consumeWindowInsets(innerPadding),
        )
      }
      entry<AppRoute.Files> {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding),
        ) {
          TopLevelHeader(
            title = "Files",
            onOpenSettings = { navigationState.navigate(AppRoute.Settings) },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
          )
          filesContent(Modifier.weight(1f).fillMaxWidth())
        }
      }
      entry<AppRoute.Settings> {
        SettingsScreen(
          isOfflineVerified = isOfflineVerified,
          onBack = { navigationState.goBack() },
          onInspectPermissions = onInspectPermissions,
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding),
        )
      }
    }

    NavDisplay(
      entries = navigationState.toDecoratedEntries(contentProvider),
      onBack = { navigationState.goBack() },
    )
  }
}

@Composable
fun FloatingCommandBar(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Surface(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .height(56.dp),
    shape = CircleShape,
    color = colors.surfaceContainerLowest,
    contentColor = colors.onSurfaceVariant,
    border = BorderStroke(1.dp, colors.outlineVariant),
    shadowElevation = 0.dp,
  ) {
    Row(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 20.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        painter = painterResource(id = R.drawable.ic_search),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
      Text(
        text = "Search or ask your files...",
        style = typography.bodyLarge,
        color = colors.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      Icon(
        painter = painterResource(id = R.drawable.ic_sparkle),
        contentDescription = null,
        tint = colors.primary,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

@Composable
fun AppBottomBar(
  selectedTab: TopLevelTab,
  onSelectTab: (TopLevelTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val itemColors = ShortNavigationBarItemDefaults.colors(
    selectedIconColor = colors.onSecondaryContainer,
    selectedTextColorTopIconPosition = colors.onSurface,
    selectedIndicatorColor = colors.secondaryContainer,
    unselectedIconColor = colors.onSurfaceVariant,
    unselectedTextColor = colors.onSurfaceVariant,
  )

  ShortNavigationBar(
    modifier = modifier,
    containerColor = colors.surfaceContainer,
    contentColor = colors.onSurface,
  ) {
    TopLevelTab.entries.forEach { tab ->
      val isSelected = tab == selectedTab
      val iconRes = when (tab) {
        TopLevelTab.Now -> if (isSelected) R.drawable.ic_now_filled else R.drawable.ic_now_outlined
        TopLevelTab.Files -> if (isSelected) R.drawable.ic_folder else R.drawable.ic_folder_outlined
      }
      val label = when (tab) {
        TopLevelTab.Now -> "Now"
        TopLevelTab.Files -> "Files"
      }
      ShortNavigationBarItem(
        selected = isSelected,
        onClick = { onSelectTab(tab) },
        colors = itemColors,
        icon = {
          Icon(
            painter = painterResource(id = iconRes),
            contentDescription = label,
          )
        },
        label = {
          Text(
            text = label,
            style = if (isSelected) {
              MaterialTheme.typography.labelMediumEmphasized
            } else {
              MaterialTheme.typography.labelMedium
            },
          )
        },
      )
    }
  }
}

@Composable
internal fun TopLevelHeader(
  title: String,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = title,
      style = typography.headlineLargeEmphasized,
      modifier = Modifier.weight(1f),
    )
    Surface(
      shape = MaterialTheme.shapes.medium,
      color = colors.surfaceContainerLow,
      contentColor = colors.onSurface,
    ) {
      IconButton(
        onClick = onOpenSettings,
        modifier = Modifier.size(44.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_settings),
          contentDescription = "Settings",
          modifier = Modifier.size(22.dp),
        )
      }
    }
  }
}

@Composable
internal fun NowTabContent(
  indexProgress: IndexProgress,
  contentPadding: PaddingValues,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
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
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val isError = indexProgress is IndexProgress.Failed
  val containerColor = when {
    isError -> colors.errorContainer
    indexProgress is IndexProgress.Completed -> colors.primaryContainer
    else -> colors.secondaryContainer
  }
  val contentColor = when {
    isError -> colors.onErrorContainer
    indexProgress is IndexProgress.Completed -> colors.onPrimaryContainer
    else -> colors.onSecondaryContainer
  }

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      when (indexProgress) {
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
            text = "${indexProgress.discoveredCount} files discovered so far.",
            style = typography.bodyMedium,
          )
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = contentColor,
            trackColor = contentColor.copy(alpha = 0.2f),
          )
        }
        is IndexProgress.Indexing -> {
          Text(text = "Indexing files on-device", style = typography.titleLargeEmphasized)
          val fileLabel = indexProgress.currentDocumentName?.let { " ($it)" }.orEmpty()
          Text(
            text = "${indexProgress.processedCount} of ${indexProgress.totalCount}$fileLabel",
            style = typography.bodyMedium,
          )
          LinearProgressIndicator(
            progress = { indexProgress.fraction },
            modifier = Modifier.fillMaxWidth(),
            color = contentColor,
            trackColor = contentColor.copy(alpha = 0.2f),
          )
        }
        is IndexProgress.Completed -> {
          Text(text = "Index up to date", style = typography.titleLargeEmphasized)
          Text(
            text = "${indexProgress.indexedCount} indexed · ${indexProgress.skippedCount} unchanged",
            style = typography.bodyMedium,
          )
        }
        is IndexProgress.Failed -> {
          Text(text = "Indexing paused", style = typography.titleLargeEmphasized)
          Text(text = indexProgress.message, style = typography.bodyMedium)
        }
      }
    }
  }
}

@Composable
internal fun SettingsScreen(
  isOfflineVerified: Boolean,
  onBack: () -> Unit,
  onInspectPermissions: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  val heroContainer = if (isOfflineVerified) colors.primaryContainer else colors.errorContainer
  val heroContent = if (isOfflineVerified) colors.onPrimaryContainer else colors.onErrorContainer

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      IconButton(onClick = onBack) {
        Icon(
          painter = painterResource(id = R.drawable.ic_arrow_back),
          contentDescription = "Back",
        )
      }
      Text(
        text = "Settings",
        style = typography.headlineSmallEmphasized,
      )
    }

    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.extraLarge,
      color = heroContainer,
      contentColor = heroContent,
    ) {
      Column(
        modifier = Modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Box(
            modifier = Modifier.size(32.dp),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              painter = painterResource(id = R.drawable.ic_shield_check),
              contentDescription = null,
              modifier = Modifier.size(28.dp),
            )
          }
          Text(
            text = if (isOfflineVerified) "100% Offline Verified" else "Network permission detected",
            style = typography.titleLargeEmphasized,
          )
        }
        Text(
          text = if (isOfflineVerified) {
            "No INTERNET permission requested. 0 bytes sent."
          } else {
            "Inspect permissions to verify app network access."
          },
          style = typography.bodyMedium,
        )
        Spacer(modifier = Modifier.height(2.dp))
        OutlinedButton(
          onClick = onInspectPermissions,
          shape = CircleShape,
          border = BorderStroke(1.dp, heroContent.copy(alpha = 0.65f)),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = heroContent),
        ) {
          Text(
            text = "Inspect permissions",
            style = typography.labelLargeEmphasized,
          )
        }
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = "Privacy & index",
        style = typography.titleSmallEmphasized,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "Index controls coming soon",
            style = typography.titleMediumEmphasized,
          )
          Text(
            text = "Per-folder AI exclusions, OCR toggles, and local index inspection will live here.",
            style = typography.bodyMedium,
            color = colors.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun NowTabShellPreview() {
  SemanticFileManagerTheme(dynamicColor = false) {
    AppShell(
      navigationState = rememberAppNavigationState(TopLevelTab.Now),
      indexProgress = IndexProgress.Completed(indexedCount = 128, skippedCount = 42, removedCount = 0),
      isOfflineVerified = true,
      onOpenCommandSearch = {},
      onInspectPermissions = {},
      filesContent = {},
    )
  }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun SettingsScreenPreview() {
  SemanticFileManagerTheme(dynamicColor = false) {
    Surface(color = MaterialTheme.colorScheme.surface) {
      SettingsScreen(
        isOfflineVerified = true,
        onBack = {},
        onInspectPermissions = {},
      )
    }
  }
}
