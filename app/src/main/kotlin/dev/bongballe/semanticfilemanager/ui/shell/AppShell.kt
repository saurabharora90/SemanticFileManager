package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import dev.bongballe.libs.design.SfmCommandBar
import dev.bongballe.libs.design.SfmCommandBarDefaults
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
  settingsContent: @Composable (PaddingValues, () -> Unit, Modifier) -> Unit,
  modifier: Modifier = Modifier,
  onScanPhotosNow: () -> Unit = {},
  hideBottomChrome: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = colors.surface,
    contentColor = colors.onSurface,
    bottomBar = {
      if (navigationState.isTopLevelRoute && !hideBottomChrome) {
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
      entry<AppRoute.Settings> {
        settingsContent(
          innerPadding,
          { navigationState.goBack() },
          Modifier
            .fillMaxSize()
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
  SfmCommandBar(
    onClick = onClick,
    modifier = modifier,
    leadingContent = { SfmCommandBarDefaults.SearchIcon() },
    trailingContent = { SfmCommandBarDefaults.SparkleIcon() },
  ) {
    SfmCommandBarDefaults.Placeholder("Search or ask your files...")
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
          val title = if (indexProgress.isFullMediaPass) {
            "Indexing photos & documents"
          } else {
            "Indexing local documents"
          }
          Text(text = title, style = typography.titleLargeEmphasized)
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
          val hasDeferredWork = indexProgress.deferredCameraCount > 0 || indexProgress.pendingOcrModelCount > 0
          val title = if (hasDeferredWork) "Documents up to date" else "Index up to date"
          Text(text = title, style = typography.titleLargeEmphasized)
          Text(
            text = "${indexProgress.indexedCount} indexed · ${indexProgress.skippedCount} unchanged",
            style = typography.bodyMedium,
          )
          if (hasDeferredWork) {
            val detailParts = buildList {
              if (indexProgress.deferredCameraCount > 0) {
                val noun = if (indexProgress.deferredCameraCount == 1) "photo" else "photos"
                add(
                  "${indexProgress.deferredCameraCount} camera $noun queued to scan while charging and idle.",
                )
              }
              if (indexProgress.pendingOcrModelCount > 0) {
                val noun = if (indexProgress.pendingOcrModelCount == 1) "file" else "files"
                add(
                  "${indexProgress.pendingOcrModelCount} $noun waiting for an on-device OCR model download.",
                )
              }
            }
            Text(
              text = detailParts.joinToString(" "),
              style = typography.bodyMedium,
            )
            if (indexProgress.deferredCameraCount > 0) {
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
          Text(text = indexProgress.message, style = typography.bodyMedium)
        }
      }
    }
  }
}
