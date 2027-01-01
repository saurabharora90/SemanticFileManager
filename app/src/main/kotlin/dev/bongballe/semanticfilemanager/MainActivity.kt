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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.features.cleanup.CleanupScreen
import dev.bongballe.features.files.FilesScreen
import dev.bongballe.features.files.PendingFilesNavigation
import dev.bongballe.features.now.NowFocusRequest
import dev.bongballe.features.now.NowScreen
import dev.bongballe.features.search.SearchBottomSheet
import dev.bongballe.features.search.SearchLaunchRequest
import dev.bongballe.features.search.SearchLaunchRequestSaver
import dev.bongballe.features.settings.SettingsScreen
import dev.bongballe.libs.base.openAddToCalendar
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import dev.bongballe.semanticfilemanager.bugreport.BugReportHost
import dev.bongballe.semanticfilemanager.navigation.AppRoute
import dev.bongballe.semanticfilemanager.navigation.TopLevelTab
import dev.bongballe.semanticfilemanager.navigation.logName
import dev.bongballe.semanticfilemanager.navigation.rememberAppNavigationState
import dev.bongballe.semanticfilemanager.notifications.InsightDeepLink
import dev.bongballe.semanticfilemanager.notifications.InsightDeepLinkCodec
import dev.bongballe.semanticfilemanager.notifications.InsightDeepLinkTarget
import dev.bongballe.semanticfilemanager.notifications.InsightDismissHandler
import dev.bongballe.semanticfilemanager.notifications.InsightNotificationPublisher
import dev.bongballe.semanticfilemanager.ui.onboarding.AppEntryDestination
import dev.bongballe.semanticfilemanager.ui.onboarding.OnboardingScreen
import dev.bongballe.semanticfilemanager.ui.onboarding.resolveAppEntryDestination
import dev.bongballe.semanticfilemanager.ui.shell.AppShell
import dev.bongballe.semanticfilemanager.work.IndexWorkScheduler
import dev.bongballe.semanticfilemanager.work.ResumeSyncGate
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ActivityKey
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.logcat

@ContributesIntoMap(AppScope::class, binding<Activity>())
@ActivityKey
@Inject
class MainActivity(
  private val viewModelFactory: MetroViewModelFactory,
  private val documentIndexer: DocumentIndexer,
  private val searchRepository: SearchRepository,
  private val userPreferencesRepository: UserPreferencesRepository,
  private val workScheduler: IndexWorkScheduler,
  private val resumeSyncGate: ResumeSyncGate,
  private val dossierLabelEnricher: DossierLabelEnricher,
  private val bugReportHost: BugReportHost,
  private val insightNotificationPublisher: InsightNotificationPublisher,
  private val insightDismissHandler: InsightDismissHandler,
) : ComponentActivity() {

  private var pendingDeepLink by mutableStateOf<InsightDeepLink?>(null)

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    InsightDeepLinkCodec.fromIntent(intent)?.let { deepLink ->
      logcat(LogPriority.DEBUG) { "Received notification deep link onNewIntent: target=${deepLink.target}" }
      pendingDeepLink = deepLink
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    pendingDeepLink = if (savedInstanceState == null) {
      InsightDeepLinkCodec.fromIntent(intent)
    } else {
      null
    }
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
      var hasNotificationPermission by remember { mutableStateOf(hasNotificationRuntimePermission(context)) }
      var notificationsEnabled by remember { mutableStateOf(areNotificationsEnabled(context)) }
      val currentRouteRef = remember { AtomicReference<String?>(null) }
      val currentRouteProvider = remember(currentRouteRef) { { currentRouteRef.get() } }
      val userPreferences by userPreferencesRepository.preferences.collectAsStateWithLifecycle(initialValue = null)
      val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
      ) {
        hasNotificationPermission = hasNotificationRuntimePermission(context)
        notificationsEnabled = areNotificationsEnabled(context)
        lifecycleScope.launch {
          userPreferencesRepository.setOnboardingCompleted(true)
        }
      }
      var notificationRationaleBeforeRequest by rememberSaveable { mutableStateOf(false) }
      val nowNotificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
      ) { granted ->
        hasNotificationPermission = hasNotificationRuntimePermission(context)
        notificationsEnabled = areNotificationsEnabled(context)
        if (!granted &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
          !notificationRationaleBeforeRequest &&
          !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
          openNotificationSettings(context)
        }
      }
      val notificationsAvailable = notificationsEnabled && hasNotificationPermission

      LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        resumeSyncGate.onStop(isChangingConfigurations = isChangingConfigurations)
      }

      LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = Environment.isExternalStorageManager()
        if (granted != hasAllFilesAccess) {
          logcat(LogPriority.INFO) {
            "All files access changed on resume: $hasAllFilesAccess -> $granted"
          }
          hasAllFilesAccess = granted
        }
        hasNotificationPermission = hasNotificationRuntimePermission(context)
        notificationsEnabled = areNotificationsEnabled(context)
        if (resumeSyncGate.shouldScheduleSyncOnResume(hasAllFilesAccess = granted)) {
          logcat(LogPriority.INFO) { "Scheduling immediate, periodic, and MediaStore observer sync" }
          workScheduler.enqueueImmediateSync()
          workScheduler.schedulePeriodicSync()
          workScheduler.ensureMediaStoreObserverScheduled()
        }
        if (granted) {
          val currentProgress = documentIndexer.progress.value
          if (currentProgress is IndexProgress.Idle || currentProgress is IndexProgress.Completed) {
            lifecycleScope.launch {
              dossierLabelEnricher.enrichAutoDossiers()
            }
          }
        }
      }

      val needsNotificationPrompt =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission
      val entryDestination = resolveAppEntryDestination(
        preferencesLoaded = userPreferences != null,
        onboardingCompleted = userPreferences?.onboardingCompleted ?: false,
        hasAllFilesAccess = hasAllFilesAccess,
        needsNotificationPrompt = needsNotificationPrompt,
      )

      LaunchedEffect(hasAllFilesAccess, userPreferences?.onboardingCompleted, needsNotificationPrompt) {
        val prefs = userPreferences ?: return@LaunchedEffect
        if (hasAllFilesAccess && !prefs.onboardingCompleted && !needsNotificationPrompt) {
          userPreferencesRepository.setOnboardingCompleted(true)
        }
      }

      if (hasAllFilesAccess) {
        LaunchedEffect(Unit) {
          documentIndexer.progress.collectLatest { progress ->
            if (progress is IndexProgress.Idle || progress is IndexProgress.Completed) {
              dossierLabelEnricher.enrichAutoDossiers()
            }
          }
        }
      }

      CompositionLocalProvider(LocalMetroViewModelFactory provides viewModelFactory) {
        SemanticFileManagerTheme {
          val motion = MaterialTheme.motionScheme
          AnimatedContent(
            targetState = entryDestination,
            transitionSpec = {
              (
                fadeIn(motion.defaultEffectsSpec()) +
                  scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)
                ) togetherWith fadeOut(motion.fastEffectsSpec())
            },
            label = "onboardingToShell",
          ) { destination ->
            when (destination) {
              AppEntryDestination.Loading -> Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface,
              ) {}
              AppEntryDestination.Onboarding -> {
                val onboardingIndexProgress by documentIndexer.progress.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) {
                  currentRouteRef.set("Onboarding")
                }
                OnboardingScreen(
                  hasAllFilesAccess = hasAllFilesAccess,
                  onboardingCompleted = userPreferences?.onboardingCompleted ?: false,
                  showNotificationStep = needsNotificationPrompt,
                  indexProgress = onboardingIndexProgress,
                  onGrantAccessClick = { openAllFilesAccessSettings(context) },
                  onAllowNotificationsClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                      !hasNotificationRuntimePermission(context)
                    ) {
                      logcat(LogPriority.INFO) { "Requesting POST_NOTIFICATIONS runtime permission" }
                      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                      lifecycleScope.launch {
                        userPreferencesRepository.setOnboardingCompleted(true)
                      }
                    }
                  },
                  onSkipNotificationsClick = {
                    logcat(LogPriority.INFO) { "User skipped notification rationale during onboarding" }
                    lifecycleScope.launch {
                      userPreferencesRepository.setOnboardingCompleted(true)
                    }
                  },
                )
              }
              AppEntryDestination.AppShell -> {
                val navigationState = rememberAppNavigationState()
                var searchRequest by rememberSaveable(stateSaver = SearchLaunchRequestSaver) {
                  mutableStateOf<SearchLaunchRequest?>(null)
                }
                var nextSearchRequestId by rememberSaveable { mutableLongStateOf(1L) }
                var shareCleanTarget by remember { mutableStateOf<DocumentId?>(null) }
                var suppressBottomChrome by remember { mutableStateOf(false) }
                var filesReselectTick by remember { mutableIntStateOf(0) }
                var pendingFilesNavigation by remember { mutableStateOf<PendingFilesNavigation?>(null) }
                var nowFocusRequest by remember { mutableStateOf<NowFocusRequest?>(null) }
                var nextNowFocusRequestId by remember { mutableLongStateOf(1L) }

                LaunchedEffect(navigationState) {
                  launch {
                    snapshotFlow { navigationState.currentRoute.logName }.collect { routeName ->
                      currentRouteRef.set(routeName)
                    }
                  }
                  launch {
                    navigationState.reselectEvents.collect { tab ->
                      if (tab == TopLevelTab.Files) {
                        filesReselectTick++
                      }
                    }
                  }
                }

                val currentDeepLink = pendingDeepLink
                if (currentDeepLink != null) {
                  LaunchedEffect(currentDeepLink) {
                    val deepLink = currentDeepLink
                    searchRequest = null
                    shareCleanTarget = null
                    deepLink.notificationId?.let(insightNotificationPublisher::cancelNotification)
                    when (deepLink.target) {
                      InsightDeepLinkTarget.NOW -> {
                        nowFocusRequest = NowFocusRequest(
                          id = nextNowFocusRequestId++,
                          insightId = deepLink.insightId,
                        )
                        navigationState.openNowRoot()
                      }
                      InsightDeepLinkTarget.CLEANUP -> {
                        nowFocusRequest = NowFocusRequest(
                          id = nextNowFocusRequestId++,
                          insightId = null,
                        )
                        navigationState.openCleanup(deepLink.insightId)
                      }
                      InsightDeepLinkTarget.ADD_DEADLINE_TO_CALENDAR -> {
                        nowFocusRequest = NowFocusRequest(
                          id = nextNowFocusRequestId++,
                          insightId = deepLink.insightId,
                        )
                        navigationState.openNowRoot()
                        val title = deepLink.calendarTitle
                        val dueDateIso = deepLink.calendarDueDateIso
                        if (title != null && dueDateIso != null) {
                          val opened = openAddToCalendar(
                            context = context,
                            title = title,
                            dueDateIso = dueDateIso,
                            description = deepLink.calendarDescription,
                          )
                          if (opened && deepLink.insightId != null) {
                            insightDismissHandler.markDone(InsightId(deepLink.insightId))
                          }
                        }
                      }
                    }
                    InsightDeepLinkCodec.clearExtras(intent)
                    pendingDeepLink = null
                  }
                }

                var searchCalloutDismissed by rememberSaveable { mutableStateOf(false) }
                val prefsSnapshot = userPreferences
                val nudgeEligible = prefsSnapshot != null &&
                  !prefsSnapshot.hasCompletedFirstSearch &&
                  !prefsSnapshot.searchNudgeDismissed
                val spotlightCommandBar = if (nudgeEligible) {
                  val hasSearchableFilesFlow = remember(searchRepository) {
                    searchRepository.observeSearchDiscovery(maxSuggestions = 0)
                      .map { it.totalSearchableCount > 0 }
                      .distinctUntilChanged()
                  }
                  val hasSearchableFiles by hasSearchableFilesFlow.collectAsStateWithLifecycle(initialValue = false)
                  val isIndexReadyFlow = remember(documentIndexer) {
                    documentIndexer.progress
                      .map { progress ->
                        progress !is IndexProgress.Scanning &&
                          progress !is IndexProgress.Indexing &&
                          progress !is IndexProgress.Failed
                      }
                      .distinctUntilChanged()
                  }
                  val isIndexReady by isIndexReadyFlow.collectAsStateWithLifecycle(initialValue = false)
                  hasSearchableFiles && isIndexReady
                } else {
                  false
                }

                AppShell(
                  navigationState = navigationState,
                  onOpenCommandSearch = {
                    searchCalloutDismissed = true
                    searchRequest = SearchLaunchRequest(id = nextSearchRequestId++)
                  },
                  hideBottomChrome = suppressBottomChrome,
                  highlightCommandBar = spotlightCommandBar,
                  showSearchCallout = spotlightCommandBar &&
                    !searchCalloutDismissed &&
                    navigationState.selectedTab == TopLevelTab.Now,
                  onDismissSearchCallout = { searchCalloutDismissed = true },
                  nowContent = { onOpenSettings, nowModifier ->
                    NowScreen(
                      onOpenSettings = onOpenSettings,
                      onReviewCleanup = {
                        logcat(LogPriority.DEBUG) { "Navigating to Review & clean from Now" }
                        navigationState.navigate(AppRoute.Cleanup())
                      },
                      onOpenDossier = { dossierId ->
                        logcat(LogPriority.DEBUG) { "Navigating to dossier from Now: id=$dossierId" }
                        pendingFilesNavigation = PendingFilesNavigation.OpenDossier(dossierId)
                        navigationState.openFilesRoot()
                      },
                      onSeeAllDossiers = {
                        logcat(LogPriority.DEBUG) { "Navigating to Dossiers lens from Now" }
                        pendingFilesNavigation = PendingFilesNavigation.OpenDossiersLens
                        navigationState.openFilesRoot()
                      },
                      onExploreFiles = {
                        logcat(LogPriority.DEBUG) { "Navigating to Files tab from Now indexing state" }
                        navigationState.openFilesRoot()
                      },
                      notificationsEnabled = notificationsAvailable,
                      onEnableNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                          !hasNotificationRuntimePermission(context)
                        ) {
                          notificationRationaleBeforeRequest =
                            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                          logcat(LogPriority.INFO) { "Requesting POST_NOTIFICATIONS runtime permission from Now" }
                          nowNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                          openNotificationSettings(context)
                        }
                      },
                      onOpenSearch = { initialQuery ->
                        searchCalloutDismissed = true
                        searchRequest = SearchLaunchRequest(
                          id = nextSearchRequestId++,
                          initialQuery = initialQuery.orEmpty(),
                        )
                      },
                      focusRequest = nowFocusRequest,
                      onConsumeFocusRequest = { nowFocusRequest = null },
                      onResolveInsights = insightNotificationPublisher::cancelNotifications,
                      modifier = nowModifier,
                    )
                  },
                  filesContent = { filesPadding, onOpenSettings, filesModifier ->
                    FilesScreen(
                      contentPadding = filesPadding,
                      onOpenSettings = onOpenSettings,
                      onShareClean = { docId ->
                        logcat(LogPriority.DEBUG) { "Opened Share Clean sheet: path=${docId.relativePath}" }
                        shareCleanTarget = docId
                      },
                      onSuppressBottomChromeChange = { suppress -> suppressBottomChrome = suppress },
                      onAskAboutDossier = { dossierId, dossierName ->
                        logcat(LogPriority.DEBUG) { "Opened search sheet for collection" }
                        searchCalloutDismissed = true
                        searchRequest = SearchLaunchRequest(
                          id = nextSearchRequestId++,
                          dossierId = dossierId,
                          dossierName = dossierName,
                        )
                      },
                      onReviewReclaimable = { focusInsightId ->
                        logcat(LogPriority.DEBUG) {
                          "Navigating to Review & clean from Files: hasFocus=${focusInsightId != null}"
                        }
                        navigationState.navigate(AppRoute.Cleanup(focusInsightId = focusInsightId))
                      },
                      onResolveInsights = insightNotificationPublisher::cancelNotifications,
                      reselectTick = filesReselectTick,
                      pendingNavigation = pendingFilesNavigation,
                      onConsumePendingNavigation = { pendingFilesNavigation = null },
                      modifier = filesModifier,
                    )
                  },
                  settingsContent = { onBack, settingsModifier ->
                    SettingsScreen(
                      onBack = onBack,
                      notificationsGranted = notificationsAvailable,
                      onOpenNotificationSettings = { openNotificationSettings(context) },
                      modifier = settingsModifier,
                    )
                  },
                  cleanupContent = { focusInsightId, onBack, cleanupModifier ->
                    CleanupScreen(
                      focusInsightId = focusInsightId,
                      onBack = onBack,
                      onResolveInsights = insightNotificationPublisher::cancelNotifications,
                      modifier = cleanupModifier,
                    )
                  },
                )

                searchRequest?.let { request ->
                  SearchBottomSheet(
                    launchRequest = request,
                    onShareClean = { documentId -> shareCleanTarget = documentId },
                    onDismissRequest = { searchRequest = null },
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
          }

          bugReportHost.Overlay(
            activity = this@MainActivity,
            indexProgressProvider = { documentIndexer.progress.value },
            currentRouteProvider = currentRouteProvider,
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
  val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
    data = "package:${context.packageName}".toUri()
  }
  try {
    context.startActivity(appIntent)
  } catch (_: ActivityNotFoundException) {
    val allFilesIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
    try {
      context.startActivity(allFilesIntent)
    } catch (_: ActivityNotFoundException) {
      openAppDetailsSettings(context, source = "all_files_access")
    }
  }
}

private fun openNotificationSettings(context: Context) {
  val notificationIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
  }
  try {
    context.startActivity(notificationIntent)
  } catch (_: ActivityNotFoundException) {
    openAppDetailsSettings(context, source = "notifications")
  }
}

private fun openAppDetailsSettings(context: Context, source: String) {
  val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
    data = "package:${context.packageName}".toUri()
  }
  try {
    context.startActivity(fallback)
  } catch (e: ActivityNotFoundException) {
    logcat("MainActivity", LogPriority.WARN) { "No settings screen available for $source: ${e.message}" }
  }
}
