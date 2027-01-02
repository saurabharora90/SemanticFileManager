package dev.bongballe.features.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.bongballe.data.embedding.EmbedderStatus
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmFolderPickerContent
import dev.bongballe.libs.design.SfmFolderPickerDefaults
import dev.bongballe.libs.design.SfmFolderPickerItem
import dev.bongballe.libs.design.SfmGroupedCard
import dev.bongballe.libs.design.SfmGroupedCardDefaults
import dev.bongballe.libs.design.SfmGroupedItem
import dev.bongballe.libs.design.SfmGroupedItemDefaults
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.LlmAvailability
import java.io.File

@Composable
internal fun LocalAiModelSheetContent(
  localModel: LocalModelSummary,
  embedderStatus: EmbedderStatus?,
  indexedEmbedderSignature: String?,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  isPreparingLocalModel: Boolean = false,
  onPrepareLocalModel: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val (badgeTone, badgeLabel) = when (localModel.availability) {
    is LlmAvailability.Ready -> SfmBadgeTone.Secondary to "Ready"
    LlmAvailability.Downloadable -> SfmBadgeTone.Warning to "Set up"
    LlmAvailability.Downloading -> SfmBadgeTone.Neutral to "Preparing"
    is LlmAvailability.Unavailable -> SfmBadgeTone.Warning to "Unavailable"
    is LlmAvailability.Error -> SfmBadgeTone.Error to "Error"
    null -> SfmBadgeTone.Neutral to "Checking"
  }
  val embedderLabel = formatEmbedderStatusForModelSheet(
    status = embedderStatus,
    indexedSignature = indexedEmbedderSignature,
  )

  val motion = MaterialTheme.motionScheme
  Column(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(motion.defaultSpatialSpec())
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 24.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = "Local AI model",
        style = typography.headlineSmallEmphasized,
        modifier = Modifier.weight(1f),
      )
      SfmStatusBadge(tone = badgeTone) {
        Text(text = badgeLabel, style = typography.labelSmallEmphasized)
      }
    }
    Text(text = localModel.headline, style = typography.titleMediumEmphasized)
    Text(text = localModel.detail, style = typography.bodyMedium, color = colors.onSurfaceVariant)
    HorizontalDivider(color = colors.outlineVariant)
    SfmGroupedCard(containerColor = colors.surfaceContainerHigh) {
      SfmGroupedItem(
        headlineContent = { SfmGroupedItemDefaults.Headline("Search embeddings") },
        supportingContent = { SfmGroupedItemDefaults.SupportingText(embedderLabel) },
      )
    }
    AnimatedContent(
      targetState = localModel.availability,
      transitionSpec = { fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
      label = "modelActionButtons",
    ) { availability ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
      ) {
        when (availability) {
          LlmAvailability.Downloadable -> {
            TextButton(onClick = onClose) {
              Text(text = "Close")
            }
            SfmPrimaryButton(
              onClick = onPrepareLocalModel,
              enabled = !isPreparingLocalModel,
            ) {
              Text(text = "Activate Gemini Nano", style = typography.labelLargeEmphasized)
            }
          }
          LlmAvailability.Downloading -> {
            SfmPrimaryButton(onClick = {}, enabled = false) {
              Text(text = "Preparing...", style = typography.labelLargeEmphasized)
            }
          }
          else -> {
            SfmPrimaryButton(onClick = onClose) {
              Text(text = "Done", style = typography.labelLargeEmphasized)
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun IndexInspectorSheetContent(
  stats: IndexStats,
  progress: IndexProgress,
  embedderStatus: EmbedderStatus?,
  onScanAllFilesNow: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val statusText = when (progress) {
    is IndexProgress.Scanning -> "Scanning storage (${formatIntegerCount(progress.discoveredCount)} found)"
    is IndexProgress.Indexing ->
      "Indexing ${formatIntegerCount(progress.processedCount)} of ${formatIntegerCount(progress.totalCount)}"
    is IndexProgress.Completed -> "Up to date"
    is IndexProgress.Failed -> "Paused: ${progress.message}"
    IndexProgress.Idle -> "Ready"
  }
  val embeddingLabel = formatEmbedderStatusForInspector(
    status = embedderStatus,
    indexedSignature = stats.embedderSignature,
  )

  val motion = MaterialTheme.motionScheme
  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 24.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(text = "Index inspector", style = typography.headlineSmallEmphasized)
    Text(
      text = "${formatFileCount(stats.totalDocumentCount)} · ${formatByteSize(stats.indexSizeBytes)}",
      style = typography.bodyMedium,
      color = colors.onSurfaceVariant,
    )
    HorizontalDivider(color = colors.outlineVariant)
    SfmGroupedCard(
      containerColor = colors.surfaceContainerHigh,
      modifier = Modifier.animateContentSize(motion.defaultSpatialSpec()),
    ) {
      InspectorStatRow("Status", statusText)
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Indexed documents", formatIntegerCount(stats.indexedDocumentCount))
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Metadata only", formatIntegerCount(stats.metadataOnlyCount))
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Pending camera photos", formatIntegerCount(stats.pendingCameraCount))
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Pending OCR models", formatIntegerCount(stats.pendingOcrModelCount))
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Failed extractions", formatIntegerCount(stats.failedDocumentCount))
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Text chunks", formatIntegerCount(stats.totalChunkCount))
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow(
        "Collections · Active insights",
        "${formatIntegerCount(stats.dossierCount)} · ${formatIntegerCount(stats.activeInsightCount)}",
      )
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Embeddings", embeddingLabel)
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
    ) {
      TextButton(onClick = onClose) {
        Text(text = "Close")
      }
      SfmPrimaryButton(onClick = onScanAllFilesNow) {
        Text(text = "Scan all files now", style = typography.labelLargeEmphasized)
      }
    }
  }
}

@Composable
private fun InspectorStatRow(label: String, value: String) {
  val typography = MaterialTheme.typography
  val colors = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = label,
      style = typography.bodyMedium,
      color = colors.onSurfaceVariant,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = value,
      style = typography.titleSmallEmphasized,
      color = colors.onSurface,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.End,
      modifier = Modifier.widthIn(max = 176.dp),
    )
  }
}

@Composable
internal fun ExcludedFoldersSheetContent(
  excludedDirs: List<String>,
  onAddFolder: () -> Unit,
  onRemoveFolder: (String) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(motion.defaultSpatialSpec())
      .padding(horizontal = 24.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(text = "Excluded folders", style = typography.headlineSmallEmphasized)
    Text(
      text = "Excluded folders are skipped during indexing and removed from search results. " +
        "Files on disk are never touched.",
      style = typography.bodyMedium,
      color = colors.onSurfaceVariant,
    )
    HorizontalDivider(color = colors.outlineVariant)
    AnimatedContent(
      targetState = excludedDirs,
      contentKey = { it.isEmpty() },
      transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
      label = "excludedFoldersContent",
    ) { targetDirs ->
      if (targetDirs.isEmpty()) {
        Text(
          text = "No folders excluded yet.",
          style = typography.bodyMedium,
          color = colors.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 8.dp),
        )
      } else {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.extraLarge,
          color = colors.surfaceContainerHigh,
          contentColor = colors.onSurface,
        ) {
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 280.dp),
          ) {
            itemsIndexed(
              targetDirs,
              key = { _, dir -> dir },
              contentType = { _, _ -> "excluded_folder_row" },
            ) { index, dir ->
              Column(
                modifier = Modifier.animateItem(
                  fadeInSpec = fadeSpec,
                  placementSpec = placementSpec,
                  fadeOutSpec = fadeSpec,
                ),
              ) {
                if (index > 0) {
                  SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
                }
                SfmGroupedItem(
                  headlineContent = { SfmGroupedItemDefaults.Headline(dir, maxLines = 1) },
                  trailingContent = {
                    TextButton(onClick = { onRemoveFolder(dir) }) {
                      Text(text = "Remove")
                    }
                  },
                )
              }
            }
          }
        }
      }
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
    ) {
      TextButton(onClick = onClose) {
        Text(text = "Done")
      }
      SfmPrimaryButton(onClick = onAddFolder) {
        Text(text = "Add folder", style = typography.labelLargeEmphasized)
      }
    }
  }
}

@Composable
internal fun ExcludeFolderPickerSheetContent(
  picker: ExcludeFolderPickerState,
  onNavigateUp: () -> Unit,
  onOpenFolder: (File) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val filesByPath = remember(picker.subdirectories) {
    picker.subdirectories.associateBy { it.absolutePath }
  }
  val folderItems = remember(picker.subdirectories) {
    picker.subdirectories.map { dir ->
      SfmFolderPickerItem(key = dir.absolutePath, name = dir.name)
    }
  }
  val breadcrumbText = remember(picker.breadcrumbs) {
    picker.breadcrumbs.joinToString(" / ") { it.label }
  }
  val confirmLabel = if (picker.alreadyExcluded) "Already excluded" else "Exclude folder"

  SfmFolderPickerContent(
    title = { SfmFolderPickerDefaults.Title("Exclude folder") },
    breadcrumbText = breadcrumbText,
    canNavigateUp = picker.breadcrumbs.size > 1,
    onNavigateUp = onNavigateUp,
    folders = folderItems,
    onOpenFolder = { item -> filesByPath[item.key]?.let(onOpenFolder) },
    dismissAction = {
      SfmFolderPickerDefaults.DismissButton(text = "Cancel", onClick = onDismiss)
    },
    confirmAction = {
      SfmFolderPickerDefaults.ConfirmButton(
        text = confirmLabel,
        enabled = picker.canExcludeHere,
        onClick = onConfirm,
      )
    },
    modifier = modifier,
  )
}

@Composable
internal fun WipeIndexConfirmDialog(
  totalDocuments: Int,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val docText = formatFileCount(totalDocuments)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Wipe AI index?") },
    text = {
      Text(
        "Remove $docText, extracted text, embeddings, collections, and insights from the local index? " +
          "Your original files on storage will not be deleted.",
      )
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
          containerColor = colors.error,
          contentColor = colors.onError,
        ),
      ) {
        Text("Wipe index")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
    },
  )
}
