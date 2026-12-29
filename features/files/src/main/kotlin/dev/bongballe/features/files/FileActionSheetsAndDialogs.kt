package dev.bongballe.features.files

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.model.DocumentType
import java.io.File
import java.util.Locale

@Composable
internal fun FileActionSheetContent(
  item: FileEntryItem,
  nowEpochMillis: Long,
  onOpenClick: () -> Unit,
  onShareCleanClick: () -> Unit,
  onShareClick: () -> Unit,
  onRenameClick: () -> Unit,
  onMoveClick: () -> Unit,
  onCopyClick: () -> Unit,
  onAddToDossierClick: () -> Unit,
  onDetailsClick: () -> Unit,
  onTrashClick: () -> Unit,
  modifier: Modifier = Modifier,
  onRemoveFromDossierClick: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val typeLabel = if (item.isDirectory) "Folder" else documentTypeLabel(item.documentType)
  val metaParts = buildList {
    add(typeLabel)
    if (!item.isDirectory) {
      add(formatByteSize(item.sizeBytes))
    } else {
      item.childCount?.let { count -> add(if (count == 1) "1 item" else "$count items") }
    }
    if (item.parentLabel.isNotBlank()) add(item.parentLabel)
    add(formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis))
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (item.isDirectory) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_folder),
          contentDescription = null,
          tint = colors.tertiary,
          modifier = Modifier.size(38.dp),
        )
      } else {
        FileThumbnailOrIcon(item = item, modifier = Modifier.size(44.dp))
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = item.name,
          style = typography.titleMediumEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = metaParts.joinToString(" · "),
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      item.dossierName?.let { dossier ->
        Surface(
          shape = CircleShape,
          color = colors.surfaceContainerHigh,
          contentColor = colors.onSurfaceVariant,
        ) {
          Text(
            text = dossier,
            style = typography.labelMediumEmphasized,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          )
        }
      }
    }

    HorizontalDivider(color = colors.outlineVariant)

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SheetQuickActionTile(
        iconRes = R.drawable.ic_files_open_in_new,
        label = "Open",
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        onClick = onOpenClick,
        modifier = Modifier.weight(1f),
      )
      if (!item.isDirectory) {
        SheetQuickActionTile(
          iconRes = R.drawable.ic_files_share_clean,
          label = "Share Clean",
          containerColor = colors.primaryContainer,
          contentColor = colors.onPrimaryContainer,
          onClick = onShareCleanClick,
          modifier = Modifier.weight(1f),
        )
        SheetQuickActionTile(
          iconRes = R.drawable.ic_files_share,
          label = "Share",
          containerColor = colors.surfaceContainerHigh,
          contentColor = colors.onSurface,
          onClick = onShareClick,
          modifier = Modifier.weight(1f),
        )
      }
      SheetQuickActionTile(
        iconRes = R.drawable.ic_files_edit,
        label = "Rename",
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        onClick = onRenameClick,
        modifier = Modifier.weight(1f),
      )
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      SheetListActionRow(
        iconRes = R.drawable.ic_files_move,
        label = "Move to folder",
        onClick = onMoveClick,
      )
      SheetListActionRow(
        iconRes = R.drawable.ic_files_copy,
        label = "Copy to...",
        onClick = onCopyClick,
      )
      if (!item.isDirectory) {
        SheetListActionRow(
          iconRes = R.drawable.ic_files_dossier,
          label = "Add to Dossier",
          onClick = onAddToDossierClick,
        )
        onRemoveFromDossierClick?.let { onRemove ->
          SheetListActionRow(
            iconRes = R.drawable.ic_files_remove_circle,
            label = "Remove from Dossier",
            onClick = onRemove,
          )
        }
      }
      SheetListActionRow(
        iconRes = R.drawable.ic_files_info,
        label = "File details",
        onClick = onDetailsClick,
      )
    }

    if (!item.isDirectory) {
      Surface(
        onClick = onTrashClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_trash),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Text(text = "Move to Trash", style = typography.titleSmallEmphasized)
        }
      }
    }
  }
}

@Composable
private fun SheetQuickActionTile(
  @DrawableRes iconRes: Int,
  label: String,
  containerColor: Color,
  contentColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    modifier = modifier.height(68.dp),
    shape = MaterialTheme.shapes.large,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
      Icon(
        painter = painterResource(id = iconRes),
        contentDescription = null,
        modifier = Modifier.size(22.dp),
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelMediumEmphasized,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun SheetListActionRow(
  @DrawableRes iconRes: Int,
  label: String,
  onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = colors.surfaceContainerHigh,
    contentColor = colors.onSurface,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Icon(
        painter = painterResource(id = iconRes),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = label,
        style = MaterialTheme.typography.titleSmallEmphasized,
        modifier = Modifier.weight(1f),
      )
      Icon(
        painter = painterResource(id = R.drawable.ic_files_chevron_right),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

@Composable
internal fun FolderPickerSheetContent(
  picker: FolderPickerState,
  onNavigateUp: () -> Unit,
  onOpenFolder: (File) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val isMove = picker.mode == FolderPickerMode.MOVE
  val count = picker.sources.size
  val headerTitle = when {
    isMove && count > 1 -> "Move $count items"
    !isMove && count > 1 -> "Copy $count items"
    isMove -> "Move to folder"
    else -> "Copy to folder"
  }
  val confirmLabel = if (isMove) "Move here" else "Copy here"

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 20.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (picker.breadcrumbs.size > 1) {
        IconButton(onClick = onNavigateUp, modifier = Modifier.size(36.dp)) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_arrow_back),
            contentDescription = "Parent folder",
            modifier = Modifier.size(20.dp),
          )
        }
      }
      Column(modifier = Modifier.weight(1f)) {
        Text(text = headerTitle, style = typography.headlineSmallEmphasized)
        Text(
          text = picker.breadcrumbs.joinToString(" / ") { it.label },
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    HorizontalDivider(color = colors.outlineVariant)

    if (picker.subdirectories.isEmpty()) {
      Text(
        text = "No subfolders here.",
        style = typography.bodyMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 16.dp),
      )
    } else {
      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 280.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        items(picker.subdirectories, key = { it.absolutePath }) { subdir ->
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onOpenFolder(subdir) },
            shape = MaterialTheme.shapes.large,
            color = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Icon(
                painter = painterResource(id = R.drawable.ic_files_folder),
                contentDescription = null,
                tint = colors.tertiary,
                modifier = Modifier.size(24.dp),
              )
              Text(
                text = subdir.name,
                style = typography.titleSmallEmphasized,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Icon(
                painter = painterResource(id = R.drawable.ic_files_chevron_right),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
      Button(
        onClick = onConfirm,
        enabled = picker.canConfirmHere,
        shape = CircleShape,
      ) {
        Text(text = confirmLabel, style = typography.labelLargeEmphasized)
      }
    }
  }
}

@Composable
internal fun RenameFileDialog(
  target: FileEntryItem,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var text by remember(target.relativePath) { mutableStateOf(target.name) }
  val isValid = text.trim().isNotEmpty() && !text.contains('/') && !text.contains('\\')

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Rename") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        label = { Text("Name") },
        isError = text.isNotEmpty() && !isValid,
      )
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(text) },
        enabled = isValid,
        shape = CircleShape,
      ) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
    },
  )
}

@Composable
internal fun FileDetailsDialog(
  target: FileEntryItem,
  nowEpochMillis: Long,
  onDismiss: () -> Unit,
) {
  val typography = MaterialTheme.typography
  val colors = MaterialTheme.colorScheme
  val typeText = if (target.isDirectory) "Folder" else documentTypeLabel(target.documentType)
  val modifiedText = formatRelativeDate(target.lastModifiedEpochMillis, nowEpochMillis)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DetailLine(label = "Type", value = typeText)
        if (!target.isDirectory) {
          DetailLine(label = "Size", value = formatByteSize(target.sizeBytes))
        }
        DetailLine(label = "Location", value = target.relativePath)
        DetailLine(label = "Modified", value = modifiedText)
        target.dossierName?.let { dossier ->
          DetailLine(label = "Dossier", value = dossier)
        }
        Text(
          text = "Indexed locally on this device.",
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text("Done")
      }
    },
  )
}

@Composable
private fun DetailLine(label: String, value: String) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
    Text(text = label, style = typography.labelSmallEmphasized, color = colors.onSurfaceVariant)
    Text(text = value, style = typography.bodyMedium, color = colors.onSurface)
  }
}

@Composable
internal fun EmptyTrashConfirmDialog(
  itemCount: Int,
  totalBytes: Long,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val countLabel = if (itemCount == 1) "1 item" else "$itemCount items"
  val sizeLabel = formatByteSize(totalBytes)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Empty Trash?") },
    text = {
      Text(
        "Permanently delete $countLabel ($sizeLabel will be freed)? This cannot be undone.",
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
        Text("Empty Trash")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
    },
  )
}

private fun documentTypeLabel(type: DocumentType): String = when (type) {
  DocumentType.PDF -> "PDF"
  DocumentType.DOCX -> "DOCX"
  DocumentType.TEXT -> "TXT"
  DocumentType.MARKDOWN -> "Markdown"
  DocumentType.IMAGE -> "Image"
  DocumentType.OTHER -> "File"
}.uppercase(Locale.US).let { upper ->
  if (type == DocumentType.IMAGE || type == DocumentType.OTHER || type == DocumentType.MARKDOWN) {
    type.name.lowercase(Locale.US).replaceFirstChar { it.uppercase(Locale.US) }
  } else {
    upper
  }
}
