package dev.bongballe.features.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.design.SfmGroupedCard
import dev.bongballe.libs.design.SfmGroupedCardDefaults
import dev.bongballe.libs.design.SfmGroupedItem
import dev.bongballe.libs.design.SfmGroupedItemDefaults
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.design.SfmNestedScaffold
import dev.bongballe.libs.design.SfmOutlinedButton
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmSnackbarHost
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.libs.model.IndexProgress
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  onBack: () -> Unit,
  notificationsGranted: Boolean,
  onOpenNotificationSettings: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: SettingsViewModel = metroViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }

  val snackbarMessage = uiState.snackbarMessage
  if (snackbarMessage != null) {
    LaunchedEffect(snackbarMessage.id) {
      snackbarHostState.showSnackbar(snackbarMessage.text)
      viewModel.dismissSnackbar()
    }
  }

  SfmNestedScaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.onSurface,
    snackbarHost = { SfmSnackbarHost(hostState = snackbarHostState) },
  ) { scaffoldPadding ->
    SettingsScreenContent(
      uiState = uiState,
      notificationsGranted = notificationsGranted,
      onBack = onBack,
      onOpenNotificationSettings = onOpenNotificationSettings,
      onOpenLocalAiModel = viewModel::openLocalAiModelSheet,
      onOcrEnabledChange = viewModel::setOcrEnabled,
      onSmartDossierLabelsChange = viewModel::setSmartDossierLabelsEnabled,
      onOpenIndexInspector = viewModel::openIndexInspectorSheet,
      onOpenExcludedFolders = viewModel::openExcludedFoldersSheet,
      onOpenWipeIndex = viewModel::openWipeIndexDialog,
      onDeadlineRemindersChange = viewModel::setDeadlineRemindersEnabled,
      onDuplicateAlertsChange = viewModel::setDuplicateAlertsEnabled,
      onWeeklyStorageDigestChange = viewModel::setWeeklyStorageDigestEnabled,
      contentPadding = scaffoldPadding,
      modifier = Modifier.fillMaxSize(),
    )
  }

  SettingsActiveOverlay(
    uiState = uiState,
    onDismiss = viewModel::dismissSheet,
    onPrepareLocalModel = viewModel::prepareLocalModel,
    onScanAllFilesNow = viewModel::scanAllFilesNow,
    onOpenExcludeFolderPicker = viewModel::openExcludeFolderPicker,
    onRemoveExcludedFolder = viewModel::removeExcludedFolder,
    onNavigatePickerUp = viewModel::navigatePickerUp,
    onOpenFolderInPicker = viewModel::openFolderInPicker,
    onConfirmExcludeFolder = viewModel::confirmExcludeCurrentFolder,
    onConfirmWipeIndex = viewModel::confirmWipeIndex,
  )
}

@Composable
internal fun SettingsScreenContent(
  uiState: SettingsUiState,
  notificationsGranted: Boolean,
  onBack: () -> Unit,
  onOpenNotificationSettings: () -> Unit,
  onOpenLocalAiModel: () -> Unit,
  onOcrEnabledChange: (Boolean) -> Unit,
  onSmartDossierLabelsChange: (Boolean) -> Unit,
  onOpenIndexInspector: () -> Unit,
  onOpenExcludedFolders: () -> Unit,
  onOpenWipeIndex: () -> Unit,
  onDeadlineRemindersChange: (Boolean) -> Unit,
  onDuplicateAlertsChange: (Boolean) -> Unit,
  onWeeklyStorageDigestChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(0.dp),
) {
  val colors = MaterialTheme.colorScheme
  val indexSummary = formatIndexSummary(uiState)
  val excludedSummary = formatExcludedFolderCount(uiState.preferences.excludedRelativeDirs.size)

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding)
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    SfmTopBar(
      navigationIcon = { SfmTopBarDefaults.BackButton(onClick = onBack) },
      title = { SfmTopBarDefaults.CompactTitle("Settings") },
    )

    PrivacyHeroCard()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SfmSectionHeader(title = { SfmSectionHeaderDefaults.Title("On-device intelligence") })
      SfmGroupedCard {
        SfmGroupedItem(
          leadingContent = { SfmGroupedItemDefaults.Icon(iconRes = R.drawable.ic_settings_ai_chip) },
          headlineContent = { SfmGroupedItemDefaults.Headline("Local AI model") },
          supportingContent = {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              ModelStatusDot(tone = uiState.localModel.tone)
              SfmGroupedItemDefaults.SupportingText(uiState.localModel.headline)
            }
          },
          trailingContent = { SfmGroupedItemDefaults.Chevron() },
          onClick = onOpenLocalAiModel,
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("OCR for screenshots & scans") },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = uiState.preferences.ocrEnabled,
              onCheckedChange = onOcrEnabledChange,
            )
          },
          onClick = { onOcrEnabledChange(!uiState.preferences.ocrEnabled) },
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Smart collection names") },
          supportingContent = {
            SfmGroupedItemDefaults.SupportingText("Improve auto-named collections with Gemini Nano")
          },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = uiState.preferences.smartDossierLabelsEnabled,
              onCheckedChange = onSmartDossierLabelsChange,
            )
          },
          onClick = { onSmartDossierLabelsChange(!uiState.preferences.smartDossierLabelsEnabled) },
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SfmSectionHeader(title = { SfmSectionHeaderDefaults.Title("Index & folders") })
      SfmGroupedCard {
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Index inspector") },
          supportingContent = { SfmGroupedItemDefaults.SupportingText(indexSummary) },
          trailingContent = { SfmGroupedItemDefaults.Chevron() },
          onClick = onOpenIndexInspector,
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Excluded folders") },
          supportingContent = { SfmGroupedItemDefaults.SupportingText(excludedSummary) },
          trailingContent = { SfmGroupedItemDefaults.Chevron() },
          onClick = onOpenExcludedFolders,
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          leadingContent = {
            SfmGroupedItemDefaults.Icon(
              iconRes = R.drawable.ic_settings_trash,
              tint = colors.error,
            )
          },
          headlineContent = {
            SfmGroupedItemDefaults.Headline("Wipe AI index", color = colors.error)
          },
          onClick = onOpenWipeIndex,
        )
      }
    }

    Column {
      SfmSectionHeader(title = { SfmSectionHeaderDefaults.Title("Proactive insights") })
      val motion = MaterialTheme.motionScheme
      AnimatedVisibility(
        visible = !notificationsGranted,
        enter = fadeIn(motion.defaultEffectsSpec()) + expandVertically(motion.defaultSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec()),
        label = "notificationsDisabledBanner",
      ) {
        Column {
          Spacer(modifier = Modifier.height(8.dp))
          NotificationsDisabledBanner(onOpenNotificationSettings = onOpenNotificationSettings)
        }
      }
      Spacer(modifier = Modifier.height(8.dp))
      SfmGroupedCard {
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Deadline reminders") },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = uiState.preferences.deadlineRemindersEnabled,
              onCheckedChange = onDeadlineRemindersChange,
            )
          },
          onClick = { onDeadlineRemindersChange(!uiState.preferences.deadlineRemindersEnabled) },
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Duplicate alerts") },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = uiState.preferences.duplicateAlertsEnabled,
              onCheckedChange = onDuplicateAlertsChange,
            )
          },
          onClick = { onDuplicateAlertsChange(!uiState.preferences.duplicateAlertsEnabled) },
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Weekly storage digest") },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = uiState.preferences.weeklyStorageDigestEnabled,
              onCheckedChange = onWeeklyStorageDigestChange,
            )
          },
          onClick = { onWeeklyStorageDigestChange(!uiState.preferences.weeklyStorageDigestEnabled) },
        )
      }
    }

    val debugVersionLabel = uiState.debugVersionLabel
    if (debugVersionLabel != null) {
      Text(
        text = debugVersionLabel,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 4.dp, bottom = 8.dp),
      )
    } else {
      Spacer(modifier = Modifier.height(8.dp))
    }
  }
}

@Composable
private fun PrivacyHeroCard(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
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
            painter = painterResource(id = R.drawable.ic_settings_shield_check),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
          )
        }
        Text(
          text = "On-device privacy",
          style = typography.titleLargeEmphasized,
        )
      }
      Text(
        text = "Your files, OCR text, and local index stay on this device. " +
          "Cloud backup is disabled and documents are never uploaded.",
        style = typography.bodyMedium,
      )
    }
  }
}

@Composable
private fun NotificationsDisabledBanner(
  onOpenNotificationSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.tertiaryContainer,
    contentColor = colors.onTertiaryContainer,
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_settings_notifications_off),
          contentDescription = null,
          modifier = Modifier.size(22.dp),
        )
        Text(
          text = "Notifications are off in Android settings. Alerts stay inside Now until enabled.",
          style = typography.bodyMedium,
          modifier = Modifier.weight(1f),
        )
      }
      SfmOutlinedButton(
        onClick = onOpenNotificationSettings,
        contentColor = colors.onTertiaryContainer,
      ) {
        Text(text = "Open settings", style = typography.labelLargeEmphasized)
      }
    }
  }
}

@Composable
private fun ModelStatusDot(tone: LocalModelStatusTone) {
  val colors = MaterialTheme.colorScheme
  val targetColor = when (tone) {
    LocalModelStatusTone.Ready -> colors.primary
    LocalModelStatusTone.Checking -> colors.outline
    LocalModelStatusTone.Unavailable -> colors.tertiary
    LocalModelStatusTone.Error -> colors.error
  }
  val dotColor = rememberLazyAnimatedColor(
    targetValue = targetColor,
    animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
  )
  Box(
    modifier = Modifier
      .size(8.dp)
      .clip(CircleShape)
      .drawBehind { drawCircle(dotColor.value) },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsActiveOverlay(
  uiState: SettingsUiState,
  onDismiss: () -> Unit,
  onPrepareLocalModel: () -> Unit,
  onScanAllFilesNow: () -> Unit,
  onOpenExcludeFolderPicker: () -> Unit,
  onRemoveExcludedFolder: (String) -> Unit,
  onNavigatePickerUp: () -> Unit,
  onOpenFolderInPicker: (File) -> Unit,
  onConfirmExcludeFolder: () -> Unit,
  onConfirmWipeIndex: () -> Unit,
) {
  when (uiState.activeSheet) {
    SettingsSheet.LocalAiModel -> SfmModalBottomSheet(onDismissRequest = onDismiss) {
      LocalAiModelSheetContent(
        localModel = uiState.localModel,
        embedderStatus = uiState.embedderStatus,
        indexedEmbedderSignature = uiState.indexStats.embedderSignature,
        onClose = onDismiss,
        isPreparingLocalModel = uiState.isPreparingLocalModel,
        onPrepareLocalModel = onPrepareLocalModel,
      )
    }
    SettingsSheet.IndexInspector -> SfmModalBottomSheet(onDismissRequest = onDismiss) {
      IndexInspectorSheetContent(
        stats = uiState.indexStats,
        progress = uiState.indexProgress,
        embedderStatus = uiState.embedderStatus,
        onScanAllFilesNow = onScanAllFilesNow,
        onClose = onDismiss,
      )
    }
    SettingsSheet.ExcludedFolders -> SfmModalBottomSheet(onDismissRequest = onDismiss) {
      val excludedDirs = remember(uiState.preferences.excludedRelativeDirs) {
        uiState.preferences.excludedRelativeDirs.sorted()
      }
      ExcludedFoldersSheetContent(
        excludedDirs = excludedDirs,
        onAddFolder = onOpenExcludeFolderPicker,
        onRemoveFolder = onRemoveExcludedFolder,
        onClose = onDismiss,
      )
    }
    SettingsSheet.ExcludeFolderPicker -> {
      val picker = uiState.folderPicker
      if (picker != null) {
        SfmModalBottomSheet(onDismissRequest = onDismiss) {
          ExcludeFolderPickerSheetContent(
            picker = picker,
            onNavigateUp = onNavigatePickerUp,
            onOpenFolder = onOpenFolderInPicker,
            onConfirm = onConfirmExcludeFolder,
            onDismiss = onDismiss,
          )
        }
      }
    }
    SettingsSheet.WipeIndexConfirm -> WipeIndexConfirmDialog(
      totalDocuments = uiState.indexStats.totalDocumentCount,
      onConfirm = onConfirmWipeIndex,
      onDismiss = onDismiss,
    )
    null -> Unit
  }
}

private fun formatIndexSummary(uiState: SettingsUiState): String = when (val progress = uiState.indexProgress) {
  is IndexProgress.Scanning -> "Scanning (${progress.discoveredCount} found)"
  is IndexProgress.Indexing -> "Indexing ${progress.processedCount} of ${progress.totalCount}"
  else -> {
    if (uiState.statsLoaded) {
      "${formatFileCount(uiState.indexStats.totalDocumentCount)} · " +
        formatByteSize(uiState.indexStats.indexSizeBytes)
    } else {
      "Checking local index..."
    }
  }
}
