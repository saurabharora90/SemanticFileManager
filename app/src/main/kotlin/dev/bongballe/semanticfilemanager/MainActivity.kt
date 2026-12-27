package dev.bongballe.semanticfilemanager

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.features.browser.BrowserScreen
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import dev.bongballe.semanticfilemanager.navigation.rememberAppNavigationState
import dev.bongballe.semanticfilemanager.ui.onboarding.OnboardingScreen
import dev.bongballe.semanticfilemanager.ui.shell.AppShell
import dev.bongballe.semanticfilemanager.work.IndexWorkScheduler
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ActivityKey
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory

@ContributesIntoMap(AppScope::class, binding<Activity>())
@ActivityKey
@Inject
class MainActivity(
  private val viewModelFactory: MetroViewModelFactory,
  private val documentIndexer: DocumentIndexer,
  private val workScheduler: IndexWorkScheduler,
) : ComponentActivity() {

  @OptIn(ExperimentalMaterial3Api::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.light(
        scrim = android.graphics.Color.TRANSPARENT,
        darkScrim = android.graphics.Color.TRANSPARENT,
      ),
      navigationBarStyle = SystemBarStyle.light(
        scrim = android.graphics.Color.TRANSPARENT,
        darkScrim = android.graphics.Color.TRANSPARENT,
      ),
    )
    window.isNavigationBarContrastEnforced = false

    setContent {
      val context = LocalContext.current
      var hasAllFilesAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }
      var showCommandSheet by remember { mutableStateOf(false) }
      val isOfflineVerified = remember(context) { isInternetPermissionAbsent(context) }
      val indexProgress by documentIndexer.progress.collectAsStateWithLifecycle()

      LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAllFilesAccess = Environment.isExternalStorageManager()
      }

      LaunchedEffect(hasAllFilesAccess) {
        if (hasAllFilesAccess) {
          workScheduler.enqueueImmediateSync()
          workScheduler.schedulePeriodicSync()
          workScheduler.scheduleMediaStoreObserver()
        }
      }

      CompositionLocalProvider(LocalMetroViewModelFactory provides viewModelFactory) {
        SemanticFileManagerTheme {
          if (!hasAllFilesAccess) {
            OnboardingScreen(
              onGrantAccessClick = { openAllFilesAccessSettings(context) },
            )
          } else {
            val navigationState = rememberAppNavigationState()
            AppShell(
              navigationState = navigationState,
              indexProgress = indexProgress,
              isOfflineVerified = isOfflineVerified,
              onOpenCommandSearch = { showCommandSheet = true },
              onInspectPermissions = { openAppDetailsSettings(context) },
              filesContent = { filesModifier -> BrowserScreen(modifier = filesModifier) },
            )

            if (showCommandSheet) {
              ModalBottomSheet(
                onDismissRequest = { showCommandSheet = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
              ) {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    text = "Search & Ask",
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                  )
                  Text(
                    text = "Instant filename lookup, hybrid semantic search, and on-device Ask " +
                      "will open from this bar in upcoming updates.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

private fun isInternetPermissionAbsent(context: Context): Boolean {
  val packageInfo =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.packageManager.getPackageInfo(
        context.packageName,
        PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
      )
    } else {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    }
  return Manifest.permission.INTERNET !in packageInfo.requestedPermissions.orEmpty()
}

private fun openAllFilesAccessSettings(context: Context) {
  val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
    data = "package:${context.packageName}".toUri()
  }
  context.startActivity(intent)
}

private fun openAppDetailsSettings(context: Context) {
  val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
    data = "package:${context.packageName}".toUri()
  }
  context.startActivity(intent)
}
