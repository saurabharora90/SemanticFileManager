package dev.bongballe.features.now

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.base.openAddToCalendar
import dev.bongballe.libs.base.openFileNatively
import dev.bongballe.libs.design.SfmEmptyStateCard
import dev.bongballe.libs.design.SfmImageViewerDialog
import dev.bongballe.libs.design.SfmNestedScaffold
import dev.bongballe.libs.design.SfmSnackbarHost
import dev.bongballe.libs.design.SfmSuggestionChip
import dev.bongballe.libs.design.SfmSuggestionChipDefaults
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.SearchSuggestionSource
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File
import kotlinx.coroutines.launch
import dev.bongballe.libs.design.R as DesignR

@Composable
fun NowScreen(
  onOpenSettings: () -> Unit,
  onReviewCleanup: () -> Unit,
  onOpenDossier: (String) -> Unit,
  onSeeAllDossiers: () -> Unit,
  onExploreFiles: () -> Unit,
  notificationsEnabled: Boolean,
  onEnableNotifications: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenSearch: (String?) -> Unit = {},
  focusRequest: NowFocusRequest? = null,
  onConsumeFocusRequest: () -> Unit = {},
  onResolveInsights: (Collection<InsightId>) -> Unit = {},
  viewModel: NowViewModel = metroViewModel(),
) {
  val context = LocalContext.current
  val actionScope = rememberCoroutineScope()
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val latestOnConsumeFocusRequest by rememberUpdatedState(onConsumeFocusRequest)

  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
    viewModel.refreshCurrentDate()
  }

  if (focusRequest != null) {
    SideEffect(focusRequest.id) {
      viewModel.setFocusInsightId(focusRequest.insightId)
      latestOnConsumeFocusRequest()
    }
  }

  LaunchedEffect(uiState.loaded, uiState.unseenInsightIds) {
    if (uiState.loaded && uiState.unseenInsightIds.isNotEmpty()) {
      viewModel.markVisibleInsightsSeen()
    }
  }

  val snackbarEvent = uiState.snackbarEvent
  if (snackbarEvent != null) {
    LaunchedEffect(snackbarEvent.id) {
      snackbarHostState.showSnackbar(message = snackbarEvent.text, duration = SnackbarDuration.Short)
      viewModel.consumeSnackbar(snackbarEvent.id)
    }
  }

  val openFileExternally: (File) -> Unit = { file ->
    actionScope.launch {
      val opened = openFileNatively(context, file, viewModel.ioContext)
      if (!opened) {
        viewModel.showMessage("No app available to open this file.")
      }
    }
  }

  NowScreenContent(
    uiState = uiState,
    snackbarHostState = snackbarHostState,
    onOpenSettings = onOpenSettings,
    onScanPhotosNow = viewModel::scanPhotosNow,
    onAddDeadlineToCalendar = { deadline ->
      val opened = openAddToCalendar(
        context = context,
        title = deadline.title,
        dueDateIso = deadline.dueDateIso,
        description = deadline.contextSnippet,
      )
      if (opened) {
        viewModel.markDeadlineAddedToCalendar(deadline.insightId, onResolveInsights)
      } else {
        viewModel.showMessage("No calendar app available.")
      }
    },
    onOpenDocument = { docId ->
      if (!viewModel.tryOpenDeadlineImage(docId)) {
        openFileExternally(viewModel.resolveFile(docId))
      }
    },
    onDismissImageViewer = viewModel::dismissImageViewer,
    onOpenExternalFile = openFileExternally,
    onDismissDeadline = { insightId ->
      viewModel.dismissDeadline(insightId, onResolveInsights)
    },
    onReviewCleanup = onReviewCleanup,
    onOpenDossier = onOpenDossier,
    onSeeAllDossiers = onSeeAllDossiers,
    notificationsEnabled = notificationsEnabled,
    onEnableNotifications = onEnableNotifications,
    onExploreFiles = onExploreFiles,
    onOpenSearch = onOpenSearch,
    onDismissSearchNudge = viewModel::dismissSearchNudge,
    modifier = modifier,
  )
}

@Composable
internal fun NowScreenContent(
  uiState: NowUiState,
  onOpenSettings: () -> Unit,
  onScanPhotosNow: () -> Unit,
  onAddDeadlineToCalendar: (NowDeadlineCardUiModel) -> Unit,
  onOpenDocument: (DocumentId) -> Unit,
  onDismissDeadline: (InsightId) -> Unit,
  onReviewCleanup: () -> Unit,
  onOpenDossier: (String) -> Unit,
  onSeeAllDossiers: () -> Unit,
  modifier: Modifier = Modifier,
  notificationsEnabled: Boolean = true,
  onEnableNotifications: () -> Unit = {},
  onExploreFiles: () -> Unit = {},
  onDismissImageViewer: () -> Unit = {},
  onOpenExternalFile: (File) -> Unit = {},
  onOpenSearch: (String?) -> Unit = {},
  onDismissSearchNudge: () -> Unit = {},
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val listState = rememberLazyListState()
  var scrolledFocusId by rememberSaveable { mutableStateOf<String?>(null) }

  LaunchedEffect(uiState.focusInsightId, uiState.deadlines) {
    val target = uiState.focusInsightId ?: run {
      scrolledFocusId = null
      return@LaunchedEffect
    }
    if (target == scrolledFocusId) return@LaunchedEffect
    val deadlineIdx = uiState.deadlines.indexOfFirst { it.insightId.value == target }
    if (deadlineIdx >= 0) {
      val headerItems = 1 +
        (if (uiState.showIndexStatusCard) 1 else 0) +
        (if (uiState.searchNudge != null) 1 else 0)
      listState.animateScrollToItem(headerItems + deadlineIdx)
      scrolledFocusId = target
    }
  }

  SfmNestedScaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = colors.surface,
    contentColor = colors.onSurface,
    snackbarHost = { SfmSnackbarHost(hostState = snackbarHostState) },
  ) { innerPadding ->
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(
        start = 16.dp,
        end = 16.dp,
        top = innerPadding.calculateTopPadding() + 12.dp,
        bottom = innerPadding.calculateBottomPadding() + 16.dp,
      ),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      item(key = "now_header", contentType = "header") {
        SfmTopBar(
          title = { SfmTopBarDefaults.Title("Now") },
          actions = {
            SfmTopBarDefaults.ActionPill {
              SfmTopBarDefaults.SettingsButton(onClick = onOpenSettings)
            }
          },
        )
      }

      if (uiState.showIndexStatusCard) {
        item(key = "index_status", contentType = "index_status") {
          NowIndexStatusCard(
            indexProgress = uiState.indexProgress,
            onScanPhotosNow = onScanPhotosNow,
          )
        }
      }

      uiState.searchNudge?.let { nudge ->
        item(key = "ready_to_search", contentType = "ready_to_search") {
          NowReadyToSearchCard(
            nudge = nudge,
            onOpenSearch = onOpenSearch,
            onDismiss = onDismissSearchNudge,
            onScanPhotosNow = onScanPhotosNow,
          )
        }
      }

      items(
        items = uiState.deadlines,
        key = { "deadline:${it.insightId.value}" },
        contentType = { "deadline_card" },
      ) { deadline ->
        NowDeadlineHeroCard(
          deadline = deadline,
          onAddToCalendar = { onAddDeadlineToCalendar(deadline) },
          onOpenSourceFile = { onOpenDocument(deadline.documentId) },
          onDismiss = { onDismissDeadline(deadline.insightId) },
        )
      }

      uiState.storageSavings?.let { savings ->
        item(key = "storage_savings", contentType = "storage_savings") {
          NowStorageSavingsHeroCard(
            savings = savings,
            onReviewCleanup = onReviewCleanup,
          )
        }
      }

      if (uiState.dossiers.isNotEmpty()) {
        item(key = "dossiers_strip", contentType = "dossiers_strip") {
          NowDossiersStrip(
            dossiers = uiState.dossiers,
            hasPinnedDossiers = uiState.hasPinnedDossiers,
            onOpenDossier = onOpenDossier,
            onSeeAllDossiers = onSeeAllDossiers,
          )
        }
      }

      if (uiState.showIndexingEmptyState) {
        item(key = "now_indexing_empty", contentType = "indexing_empty_state") {
          NowIndexingEmptyStateCard(
            notificationsEnabled = notificationsEnabled,
            onEnableNotifications = onEnableNotifications,
            onExploreFiles = onExploreFiles,
          )
        }
      }

      if (uiState.showEmptyState) {
        item(key = "now_empty", contentType = "empty_state") {
          SfmEmptyStateCard(
            icon = {
              Icon(
                painter = painterResource(id = DesignR.drawable.ic_design_sparkle),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(32.dp),
              )
            },
            title = {
              Text(text = "All caught up", style = typography.titleMediumEmphasized)
            },
            subtitle = {
              Text(
                text = "Deadlines, duplicate cleanup cards, and collections will appear here " +
                  "as your local index updates.",
                style = typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            },
            action = if (uiState.emptyStateSuggestions.isNotEmpty()) {
              {
                FlowRow(
                  modifier = Modifier.padding(top = 6.dp),
                  horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  uiState.emptyStateSuggestions.forEach { suggestion ->
                    SfmSuggestionChip(
                      label = suggestion.query,
                      onClick = { onOpenSearch(suggestion.query) },
                      badge = if (suggestion.source == SearchSuggestionSource.OCR_IMAGE) {
                        { SfmSuggestionChipDefaults.OcrBadge() }
                      } else {
                        null
                      },
                    )
                  }
                }
              }
            } else {
              null
            },
          )
        }
      }
    }
  }

  uiState.imageViewer?.let { viewer ->
    SfmImageViewerDialog(
      items = viewer.items,
      initialKey = viewer.initialKey,
      onDismissRequest = onDismissImageViewer,
      onOpenExternal = { item -> item.file?.let(onOpenExternalFile) },
    )
  }
}
