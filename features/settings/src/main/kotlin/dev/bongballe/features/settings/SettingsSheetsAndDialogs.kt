package dev.bongballe.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import java.io.File

@Composable
internal fun LocalAiModelSheetContent(
  localModel: LocalModelSummary,
  embedderAvailable: Boolean?,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val badgeTone = when (localModel.tone) {
    LocalModelStatusTone.Ready -> SfmBadgeTone.Secondary
    LocalModelStatusTone.Checking -> SfmBadgeTone.Neutral
    LocalModelStatusTone.Unavailable -> SfmBadgeTone.Warning
    LocalModelStatusTone.Error -> SfmBadgeTone.Error
  }
  val badgeLabel = when (localModel.tone) {
    LocalModelStatusTone.Ready -> "Ready"
    LocalModelStatusTone.Checking -> "Checking"
    LocalModelStatusTone.Unavailable -> "Unavailable"
    LocalModelStatusTone.Error -> "Error"
  }
  val embedderLabel = when (embedderAvailable) {
    true -> "Semantic embeddings ready"
    false -> "Keyword-only search mode (BM25)"
    null -> "Checking embedding engine..."
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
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
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      SfmPrimaryButton(onClick = onClose) {
        Text(text = "Done", style = typography.labelLargeEmphasized)
      }
    }
  }
}

@Composable
internal fun IndexInspectorSheetContent(
  stats: IndexStats,
  progress: IndexProgress,
  onScanAllFilesNow: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val statusText = when (progress) {
    is IndexProgress.Scanning -> "Scanning storage (${progress.discoveredCount} found)"
    is IndexProgress.Indexing -> "Indexing ${progress.processedCount} of ${progress.totalCount}"
    is IndexProgress.Completed -> "Up to date"
    is IndexProgress.Failed -> "Paused: ${progress.message}"
    IndexProgress.Idle -> "Ready"
  }
  val embeddingLabel = stats.embedderSignature ?: "Keyword-only (BM25)"

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 24.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(text = "Index inspector", style = typography.headlineSmallEmphasized)
    Text(
      text = "${formatFileCount(stats.totalDocumentCount)} · ${formatSettingsByteSize(stats.indexSizeBytes)}",
      style = typography.bodyMedium,
      color = colors.onSurfaceVariant,
    )
    HorizontalDivider(color = colors.outlineVariant)
    SfmGroupedCard(containerColor = colors.surfaceContainerHigh) {
      InspectorStatRow("Status", statusText)
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Indexed documents", stats.indexedDocumentCount.toString())
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Metadata only", stats.metadataOnlyCount.toString())
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Pending camera photos", stats.pendingCameraCount.toString())
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Pending OCR models", stats.pendingOcrModelCount.toString())
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Failed extractions", stats.failedDocumentCount.toString())
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Text chunks", stats.totalChunkCount.toString())
      SfmGroupedCardDefaults.Divider(color = colors.surfaceContainerLow)
      InspectorStatRow("Dossiers · Active insights", "${stats.dossierCount} · ${stats.activeInsightCount}")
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
      modifier = Modifier.weight(1f),
    )
    Text(
      text = value,
      style = typography.titleSmallEmphasized,
      color = colors.onSurface,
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

  Column(
    modifier = modifier
      .fillMaxWidth()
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
    if (excludedDirs.isEmpty()) {
      Text(
        text = "No folders excluded yet.",
        style = typography.bodyMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
      )
    } else {
      SfmGroupedCard(containerColor = colors.surfaceContainerHigh) {
        excludedDirs.forEachIndexed { index, dir ->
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
  val filesByPath = picker.subdirectories.associateBy { it.absolutePath }
  val folderItems = picker.subdirectories.map { dir ->
    SfmFolderPickerItem(key = dir.absolutePath, name = dir.name)
  }
  val confirmLabel = if (picker.alreadyExcluded) "Already excluded" else "Exclude folder"

  SfmFolderPickerContent(
    title = { SfmFolderPickerDefaults.Title("Exclude folder") },
    breadcrumbText = picker.breadcrumbs.joinToString(" / ") { it.label },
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
        "Remove $docText, extracted text, embeddings, dossiers, and insights from the local index? " +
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
