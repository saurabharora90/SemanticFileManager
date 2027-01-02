package dev.bongballe.features.search

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.base.openAddToCalendar
import dev.bongballe.libs.base.openFileNatively
import dev.bongballe.libs.design.SfmEmptyStateCard
import dev.bongballe.libs.design.SfmImageViewerDialog
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmSnackbarHost
import dev.bongballe.libs.design.rememberSfmBottomSheetState
import dev.bongballe.libs.model.A2uiAction
import dev.bongballe.libs.model.DocumentId
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import dev.bongballe.libs.design.R as DesignR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchBottomSheet(
  launchRequest: SearchLaunchRequest,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  onShareClean: (DocumentId) -> Unit = {},
  viewModel: SearchViewModel = metroViewModel(),
) {
  val context = LocalContext.current
  val actionScope = rememberCoroutineScope()
  val keyboardController = LocalSoftwareKeyboardController.current
  val sheetState = rememberSfmBottomSheetState()
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  var isSheetExpanded by remember(sheetState) {
    mutableStateOf(sheetState.currentValue == SheetValue.Expanded && !sheetState.isAnimationRunning)
  }
  var isDismissing by remember { mutableStateOf(false) }

  LaunchedEffect(launchRequest.id) {
    viewModel.applyLaunchRequest(launchRequest)
  }

  LaunchedEffect(sheetState) {
    if (!isSheetExpanded) {
      snapshotFlow {
        sheetState.currentValue == SheetValue.Expanded && !sheetState.isAnimationRunning
      }.first { it }
      isSheetExpanded = true
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      if (context.findActivity()?.isChangingConfigurations != true) {
        viewModel.resetSession()
      }
    }
  }

  val snackbarEvent = uiState.snackbarEvent
  if (snackbarEvent != null) {
    LaunchedEffect(snackbarEvent.id) {
      snackbarHostState.showSnackbar(message = snackbarEvent.text, duration = SnackbarDuration.Short)
      viewModel.consumeSnackbar(snackbarEvent.id)
    }
  }

  val dismissSheet: () -> Unit = {
    viewModel.resetSession()
    onDismissRequest()
  }

  val dismissWithAnimation: () -> Unit = {
    if (!isDismissing) {
      isDismissing = true
      keyboardController?.hide()
      actionScope.launch {
        try {
          sheetState.hide()
        } finally {
          dismissSheet()
        }
      }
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

  val openDocument: (DocumentId) -> Unit = { docId ->
    viewModel.onResultOpened()
    if (!viewModel.tryOpenResultImage(docId)) {
      openFileExternally(viewModel.resolveFile(docId))
    }
  }

  val handleAction: (A2uiAction) -> Unit = { action ->
    when (action) {
      is A2uiAction.OpenDocument -> openDocument(action.documentId)
      is A2uiAction.AddDeadlineReminder -> {
        val citation = uiState.askState.answer?.citations?.firstOrNull { it.documentId == action.documentId }
        val description = citation?.let {
          val pagePart = it.pageNumber?.let { p -> " (p.$p)" }.orEmpty()
          "${it.displayName}$pagePart: ${it.excerpt}".trim().takeIf(String::isNotBlank)
        } ?: action.documentId.relativePath.substringAfterLast('/')
        val opened = openAddToCalendar(
          context = context,
          title = action.title,
          dueDateIso = action.dueDateIso,
          description = description,
        )
        if (!opened) {
          viewModel.showMessage("No calendar app available.")
        }
      }
      is A2uiAction.RedactAndShare -> {
        keyboardController?.hide()
        dismissSheet()
        onShareClean(action.documentId)
      }
      is A2uiAction.CompareDocuments -> {
        viewModel.compareDocuments(action.previousDocumentId, action.latestDocumentId)
      }
    }
  }

  SfmModalBottomSheet(
    onDismissRequest = dismissSheet,
    modifier = modifier,
    sheetState = sheetState,
  ) {
    SearchSheetContent(
      uiState = uiState,
      focusRequestKey = launchRequest.id.takeIf { isSheetExpanded && launchRequest.initialQuery.isBlank() },
      snackbarHostState = snackbarHostState,
      onQueryChange = viewModel::onQueryChange,
      onSubmitQuery = viewModel::onSubmitQuery,
      onClearQuery = viewModel::clearQuery,
      onClearScope = viewModel::clearScope,
      onSelectSuggestion = viewModel::onSelectSuggestion,
      onAskOnDevice = viewModel::askOnDevice,
      onOpenDocument = openDocument,
      onDismissImageViewer = viewModel::dismissImageViewer,
      onOpenExternalFile = openFileExternally,
      onAction = handleAction,
      onDone = dismissWithAnimation,
    )
  }
}

@Composable
internal fun SearchSheetContent(
  uiState: SearchUiState,
  onQueryChange: (String) -> Unit,
  onSubmitQuery: () -> Unit,
  onClearQuery: () -> Unit,
  onClearScope: () -> Unit,
  onSelectSuggestion: (String) -> Unit,
  onAskOnDevice: () -> Unit,
  onOpenDocument: (DocumentId) -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier,
  onAction: (A2uiAction) -> Unit = {},
  onDismissImageViewer: () -> Unit = {},
  onOpenExternalFile: (File) -> Unit = {},
  focusRequestKey: Long? = null,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val context = LocalContext.current
  val isPreview = LocalInspectionMode.current
  val thumbnailSizePx = with(LocalDensity.current) { 40.dp.roundToPx() }
  val highlightRegex = remember(uiState.resultsQuery) {
    compileQueryHighlightRegex(uiState.resultsQuery)
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 320.dp, max = 640.dp)
      .navigationBarsPadding()
      .imePadding(),
  ) {
    SearchInputHeader(
      query = uiState.query,
      queryRevision = uiState.queryRevision,
      scopedDossierName = uiState.scopedDossierName,
      focusRequestKey = focusRequestKey,
      onQueryChange = onQueryChange,
      onSubmitQuery = onSubmitQuery,
      onClearQuery = onClearQuery,
      onClearScope = onClearScope,
      onDone = onDone,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )

    if (uiState.isSearching) {
      LinearProgressIndicator(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 4.dp),
        color = colors.primary,
        trackColor = colors.primaryContainer.copy(alpha = 0.4f),
      )
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (uiState.isZeroQuery) {
        item(key = "zero_query", contentType = "zero_query") {
          SearchZeroQueryContent(
            discovery = uiState.discovery,
            scopedDossierName = uiState.scopedDossierName,
            onSelectSuggestion = onSelectSuggestion,
          )
        }
      } else {
        if (uiState.askState.isLoading) {
          item(key = "ask_loading", contentType = "ask_loading") {
            SearchAskLoadingCard()
          }
        } else {
          val answer = uiState.askState.answer
          if (answer != null) {
            item(key = "ask_answer", contentType = "ask_answer") {
              SearchAskAnswerCard(
                answer = answer,
                onOpenDocument = onOpenDocument,
                onAction = onAction,
                comparisonState = uiState.askState.comparisonState,
              )
            }
          } else if (uiState.canAskOnDevice) {
            item(key = "ask_prompt", contentType = "ask_prompt") {
              SearchAskPromptChip(
                matchingFileCount = uiState.contentHits.size,
                onClick = onAskOnDevice,
              )
            }
          }
        }

        if (uiState.contentHits.isNotEmpty()) {
          if (uiState.askState.isLoading || uiState.askState.answer != null) {
            item(key = "matching_files_header", contentType = "section_header") {
              SfmSectionHeader(
                title = { SfmSectionHeaderDefaults.Title("Matching files (${uiState.contentHits.size})") },
              )
            }
          }
          items(
            items = uiState.contentHits,
            key = { "content:${it.documentId.relativePath}" },
            contentType = { "result_row" },
          ) { item ->
            SearchResultRow(
              item = item,
              highlightRegex = highlightRegex,
              isPreview = isPreview,
              context = context,
              thumbnailSizePx = thumbnailSizePx,
              onClick = { onOpenDocument(item.documentId) },
            )
          }
        }

        if (uiState.instantHits.isNotEmpty()) {
          if (uiState.contentHits.isNotEmpty()) {
            item(key = "filename_header", contentType = "section_header") {
              SfmSectionHeader(
                title = { SfmSectionHeaderDefaults.Title("Filename matches") },
              )
            }
          }
          items(
            items = uiState.instantHits,
            key = { "instant:${it.documentId.relativePath}" },
            contentType = { "result_row" },
          ) { item ->
            SearchResultRow(
              item = item,
              highlightRegex = highlightRegex,
              isPreview = isPreview,
              context = context,
              thumbnailSizePx = thumbnailSizePx,
              onClick = { onOpenDocument(item.documentId) },
            )
          }
        }

        if (uiState.showNoMatches) {
          item(key = "no_matches", contentType = "empty_state") {
            SfmEmptyStateCard(
              icon = {
                Icon(
                  painter = painterResource(id = DesignR.drawable.ic_design_search),
                  contentDescription = null,
                  tint = colors.onSurfaceVariant,
                  modifier = Modifier.size(32.dp),
                )
              },
              title = {
                Text(
                  text = "No matches found",
                  style = typography.titleMediumEmphasized,
                )
              },
              subtitle = {
                Text(
                  text = "Try a shorter keyword or check that the file is in an indexed folder.",
                  style = typography.bodyMedium,
                  color = colors.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
              },
            )
          }
        }
      }
    }

    SfmSnackbarHost(hostState = snackbarHostState)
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}
