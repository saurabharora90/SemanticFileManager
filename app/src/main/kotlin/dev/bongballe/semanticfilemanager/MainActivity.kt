package dev.bongballe.semanticfilemanager

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.features.files.FilesScreen
import dev.bongballe.features.settings.SettingsScreen
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import dev.bongballe.semanticfilemanager.bugreport.BugReportHost
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab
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
import logcat.LogPriority
import logcat.logcat

@ContributesIntoMap(AppScope::class, binding<Activity>())
@ActivityKey
@Inject
class MainActivity(
  private val viewModelFactory: MetroViewModelFactory,
  private val documentIndexer: DocumentIndexer,
  private val workScheduler: IndexWorkScheduler,
  private val dossierLabelEnricher: DossierLabelEnricher,
  private val bugReportHost: BugReportHost,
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
      var notificationsEnabled by remember { mutableStateOf(areNotificationsEnabled(context)) }
      var showCommandSheet by remember { mutableStateOf(false) }
      var commandSheetContext by remember { mutableStateOf<String?>(null) }
      var shareCleanTarget by remember { mutableStateOf<DocumentId?>(null) }
      var suppressBottomChrome by remember { mutableStateOf(false) }
      var requestedNotifications by rememberSaveable { mutableStateOf(false) }
      var resumeTick by remember { mutableIntStateOf(0) }
      val indexProgress by documentIndexer.progress.collectAsStateWithLifecycle()
      val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
      ) {
        notificationsEnabled = areNotificationsEnabled(context)
      }

      LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = Environment.isExternalStorageManager()
        if (granted != hasAllFilesAccess) {
          logcat(LogPriority.INFO) {
            "All files access changed on resume: $hasAllFilesAccess -> $granted"
          }
          hasAllFilesAccess = granted
        }
        notificationsEnabled = areNotificationsEnabled(context)
        resumeTick++
        if (granted) {
          logcat(LogPriority.DEBUG) { "Ensuring periodic and MediaStore observer sync on resume" }
          workScheduler.schedulePeriodicSync()
          workScheduler.ensureMediaStoreObserverScheduled()
        }
      }

      LaunchedEffect(hasAllFilesAccess) {
        if (hasAllFilesAccess) {
          logcat(LogPriority.INFO) { "Scheduling immediate, periodic, and MediaStore observer sync" }
          workScheduler.enqueueImmediateSync()
          workScheduler.schedulePeriodicSync()
          workScheduler.ensureMediaStoreObserverScheduled()
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !requestedNotifications &&
            !hasNotificationRuntimePermission(context)
          ) {
            logcat(LogPriority.INFO) { "Requesting POST_NOTIFICATIONS runtime permission" }
            requestedNotifications = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          }
        }
      }

      LaunchedEffect(hasAllFilesAccess, indexProgress, resumeTick) {
        if (hasAllFilesAccess &&
          (
            indexProgress is dev.bongballe.libs.model.IndexProgress.Idle ||
              indexProgress is dev.bongballe.libs.model.IndexProgress.Completed
            )
        ) {
          dossierLabelEnricher.enrichAutoDossiers()
        }
      }

      CompositionLocalProvider(LocalMetroViewModelFactory provides viewModelFactory) {
        SemanticFileManagerTheme {
          val motion = MaterialTheme.motionScheme
          AnimatedContent(
            targetState = hasAllFilesAccess,
            transitionSpec = {
              (
                fadeIn(motion.defaultEffectsSpec()) +
                  scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)
                ) togetherWith fadeOut(motion.fastEffectsSpec())
            },
            label = "onboardingToShell",
          ) { granted ->
            if (!granted) {
              OnboardingScreen(
                onGrantAccessClick = { openAllFilesAccessSettings(context) },
              )
            } else {
              val navigationState = rememberAppNavigationState()
              var filesReselectTick by remember { mutableIntStateOf(0) }

              LaunchedEffect(navigationState) {
                navigationState.reselectEvents.collect { tab ->
                  if (tab == TopLevelTab.Files) {
                    filesReselectTick++
                  }
                }
              }

              AppShell(
                navigationState = navigationState,
                indexProgress = indexProgress,
                onOpenCommandSearch = {
                  commandSheetContext = null
                  showCommandSheet = true
                },
                onScanPhotosNow = { workScheduler.enqueueFullSync() },
                hideBottomChrome = suppressBottomChrome,
                filesContent = { filesPadding, onOpenSettings, filesModifier ->
                  FilesScreen(
                    contentPadding = filesPadding,
                    onOpenSettings = onOpenSettings,
                    onShareClean = { docId ->
                      logcat(LogPriority.DEBUG) { "Opened Share Clean sheet: path=${docId.relativePath}" }
                      shareCleanTarget = docId
                    },
                    onSuppressBottomChromeChange = { suppress -> suppressBottomChrome = suppress },
                    onAskAboutDossier = { dossierName ->
                      logcat(LogPriority.DEBUG) { "Opened command sheet for dossier" }
                      commandSheetContext = "Ask about $dossierName"
                      showCommandSheet = true
                    },
                    onReviewReclaimable = {
                      logcat(LogPriority.DEBUG) { "Opened command sheet for reclaimable cleanup" }
                      commandSheetContext = "Duplicate & Cleanup Review"
                      showCommandSheet = true
                    },
                    reselectTick = filesReselectTick,
                    modifier = filesModifier,
                  )
                },
                settingsContent = { onBack, settingsModifier ->
                  SettingsScreen(
                    onBack = onBack,
                    notificationsGranted = notificationsEnabled,
                    onOpenNotificationSettings = { openNotificationSettings(context) },
                    modifier = settingsModifier,
                  )
                },
              )

              if (showCommandSheet) {
                PlaceholderBottomSheet(
                  title = commandSheetContext ?: "Search & Ask",
                  body = "Instant filename lookup, hybrid semantic search, and on-device Ask " +
                    "will open from this bar in upcoming updates.",
                  onDismissRequest = {
                    showCommandSheet = false
                    commandSheetContext = null
                  },
                )
              }

              shareCleanTarget?.let { target ->
                PlaceholderBottomSheet(
                  title = "Share Clean",
                  body = "On-device redaction for ${target.relativePath.substringAfterLast('/')} " +
                    "arrives in an upcoming PR.",
                  onDismissRequest = { shareCleanTarget = null },
                )
              }
            }
          }

          bugReportHost.Overlay(
            activity = this@MainActivity,
            indexProgress = indexProgress,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceholderBottomSheet(
  title: String,
  body: String,
  onDismissRequest: () -> Unit,
) {
  SfmModalBottomSheet(onDismissRequest = onDismissRequest) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(bottom = 32.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.headlineSmallEmphasized,
      )
      Text(
        text = body,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private fun areNotificationsEnabled(context: Context): Boolean =
  NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun hasNotificationRuntimePermission(context: Context): Boolean =
  Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED

private fun openAllFilesAccessSettings(context: Context) {
  val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
    data = "package:${context.packageName}".toUri()
  }
  context.startActivity(intent)
}

private fun openNotificationSettings(context: Context) {
  val notificationIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
  }
  try {
    context.startActivity(notificationIntent)
  } catch (_: ActivityNotFoundException) {
    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
      data = "package:${context.packageName}".toUri()
    }
    context.startActivity(fallback)
  }
}
