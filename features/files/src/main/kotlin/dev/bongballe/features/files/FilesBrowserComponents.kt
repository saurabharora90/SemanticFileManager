package dev.bongballe.features.files

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmEmptyStateCard
import dev.bongballe.libs.design.SfmOutlinedButton
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.model.DocumentType
import java.io.File

@Composable
internal fun BreadcrumbStorageBar(
  breadcrumbs: List<BreadcrumbSegment>,
  freeSpaceLabel: String,
  onBreadcrumbClick: (File) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier
        .weight(1f)
        .horizontalScroll(rememberScrollState()),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Icon(
        painter = painterResource(id = R.drawable.ic_files_folder_outlined),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
      )
      Spacer(modifier = Modifier.width(4.dp))
      breadcrumbs.forEachIndexed { index, segment ->
        val isLast = index == breadcrumbs.lastIndex
        Text(
          text = segment.label,
          style = if (isLast) typography.labelLargeEmphasized else typography.labelLarge,
          color = if (isLast) colors.onSurface else colors.onSurfaceVariant,
          maxLines = 1,
          modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = !isLast) { onBreadcrumbClick(segment.directory) }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        )
        if (!isLast) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_chevron_right),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }
    if (freeSpaceLabel.isNotBlank()) {
      SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
        Text(
          text = freeSpaceLabel,
          style = typography.labelMediumEmphasized,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
internal fun FoldersLensList(
  folders: List<FileEntryItem>,
  files: List<FileEntryItem>,
  viewMode: FilesViewMode,
  sortOrder: FilesSortOrder,
  selectedPaths: Set<String>,
  isSelectionMode: Boolean,
  nowEpochMillis: Long,
  bottomContentPadding: PaddingValues,
  onFolderClick: (FileEntryItem) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (folders.isNotEmpty()) {
      item(key = "header_folders") { SectionHeaderRow(title = "Folders") }
      items(folders, key = { "dir:${it.relativePath}" }) { folder ->
        FolderListRow(
          item = folder,
          nowEpochMillis = nowEpochMillis,
          isSelectionMode = isSelectionMode,
          isSelected = folder.relativePath in selectedPaths,
          onClick = { onFolderClick(folder) },
          onLongClick = { onItemLongClick(folder) },
          onMoreClick = { onMoreClick(folder) },
        )
      }
    }
    if (files.isNotEmpty()) {
      item(key = "header_files") {
        FilesSectionHeaderWithSort(
          sortOrder = sortOrder,
          onSortSelect = onSortSelect,
          modifier = Modifier.padding(top = if (folders.isNotEmpty()) 8.dp else 0.dp),
        )
      }
      if (viewMode == FilesViewMode.LIST) {
        items(files, key = { "file:${it.relativePath}" }) { file ->
          FileListRow(
            item = file,
            nowEpochMillis = nowEpochMillis,
            isSelectionMode = isSelectionMode,
            isSelected = file.relativePath in selectedPaths,
            onClick = { onFileClick(file) },
            onLongClick = { onItemLongClick(file) },
            onMoreClick = { onMoreClick(file) },
          )
        }
      } else {
        val rows = files.chunked(2)
        items(rows, key = { pair -> "grid:${pair.joinToString { it.relativePath }}" }) { pair ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            pair.forEach { file ->
              FileGridCard(
                item = file,
                nowEpochMillis = nowEpochMillis,
                isSelectionMode = isSelectionMode,
                isSelected = file.relativePath in selectedPaths,
                onClick = { onFileClick(file) },
                onLongClick = { onItemLongClick(file) },
                onMoreClick = { onMoreClick(file) },
                modifier = Modifier
                  .weight(1f)
                  .fillMaxHeight(),
              )
            }
            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
          }
        }
      }
    }
    if (folders.isEmpty() && files.isEmpty()) {
      item(key = "empty_folder") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_folder_outlined,
          title = "This folder is empty",
          subtitle = "Documents and screenshots added here will show up automatically.",
        )
      }
    }
  }
}

@Composable
internal fun SectionHeaderRow(
  title: String,
  modifier: Modifier = Modifier,
) {
  SfmSectionHeader(
    title = { SfmSectionHeaderDefaults.Title(title) },
    modifier = modifier,
  )
}

@Composable
private fun FilesSectionHeaderWithSort(
  sortOrder: FilesSortOrder,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  var expanded by remember { mutableStateOf(false) }

  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = "Files",
      style = typography.titleSmallEmphasized,
      color = colors.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
    Box {
      Surface(
        onClick = { expanded = true },
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_sort),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
          )
          Text(text = sortOrder.label, style = typography.labelMediumEmphasized)
        }
      }
      DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        FilesSortOrder.entries.forEach { order ->
          DropdownMenuItem(
            text = { Text(order.label) },
            onClick = {
              expanded = false
              onSortSelect(order)
            },
            leadingIcon = {
              if (order == sortOrder) {
                Icon(
                  painter = painterResource(id = R.drawable.ic_files_check),
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
              }
            },
          )
        }
      }
    }
  }
}

@Composable
private fun SelectionCheckIndicator(isSelected: Boolean) {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .size(24.dp)
      .clip(CircleShape)
      .then(
        if (isSelected) {
          Modifier.background(colors.primary)
        } else {
          Modifier.border(width = 2.dp, color = colors.outline, shape = CircleShape)
        },
      ),
    contentAlignment = Alignment.Center,
  ) {
    if (isSelected) {
      Icon(
        painter = painterResource(id = R.drawable.ic_files_check),
        contentDescription = "Selected",
        tint = colors.onPrimary,
        modifier = Modifier.size(16.dp),
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderListRow(
  item: FileEntryItem,
  nowEpochMillis: Long,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  modifier: Modifier = Modifier,
  isSelectionMode: Boolean = false,
  isSelected: Boolean = false,
  onLongClick: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val countLabel = item.childCount?.let { count -> if (count == 1) "1 item" else "$count items" }
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val subtitle = listOfNotNull(countLabel, dateLabel).joinToString(" · ")
  val containerColor = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow
  val contentColor = if (isSelected) colors.onPrimaryContainer else colors.onSurface

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.large)
      .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    shape = MaterialTheme.shapes.large,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Row(
      modifier = Modifier.padding(
        start = 12.dp,
        end = if (isSelectionMode) 14.dp else 2.dp,
        top = 12.dp,
        bottom = 12.dp,
      ),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (isSelectionMode) {
        SelectionCheckIndicator(isSelected = isSelected)
      }
      Icon(
        painter = painterResource(id = R.drawable.ic_files_folder),
        contentDescription = null,
        tint = if (isSelected) colors.onPrimaryContainer else colors.tertiary,
        modifier = Modifier.size(28.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = item.name,
          style = typography.titleSmallEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitle,
          style = typography.bodySmall,
          color = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
          maxLines = 1,
        )
      }
      if (!isSelectionMode) {
        IconButton(onClick = onMoreClick) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_more_vert),
            contentDescription = "More actions for ${item.name}",
            tint = colors.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileListRow(
  item: FileEntryItem,
  nowEpochMillis: Long,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  modifier: Modifier = Modifier,
  isSelectionMode: Boolean = false,
  isSelected: Boolean = false,
  onLongClick: () -> Unit = {},
  showParentPill: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val subtitle = "${formatByteSize(item.sizeBytes)} · $dateLabel"
  val containerColor = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow
  val contentColor = if (isSelected) colors.onPrimaryContainer else colors.onSurface

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.large)
      .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    shape = MaterialTheme.shapes.large,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Row(
      modifier = Modifier.padding(
        start = 12.dp,
        end = if (isSelectionMode) 14.dp else 2.dp,
        top = 12.dp,
        bottom = 12.dp,
      ),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (isSelectionMode) {
        SelectionCheckIndicator(isSelected = isSelected)
      }
      FileThumbnailOrIcon(item = item, modifier = Modifier.size(40.dp))
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = item.name,
          style = typography.titleSmallEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitle,
          style = typography.bodySmall,
          color = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (showParentPill && item.parentLabel.isNotBlank()) {
          Spacer(modifier = Modifier.height(2.dp))
          Surface(
            shape = CircleShape,
            border = BorderStroke(1.dp, colors.outlineVariant),
            color = colors.surfaceContainerLowest,
            contentColor = colors.onSurfaceVariant,
          ) {
            Text(
              text = item.parentLabel,
              style = typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
          }
        }
      }
      item.badge?.let { badge ->
        if (!isSelectionMode) SemanticFileBadgePill(badge = badge)
      }
      if (!isSelectionMode) {
        IconButton(onClick = onMoreClick) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_more_vert),
            contentDescription = "More actions for ${item.name}",
            tint = colors.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileGridCard(
  item: FileEntryItem,
  nowEpochMillis: Long,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  modifier: Modifier = Modifier,
  isSelectionMode: Boolean = false,
  isSelected: Boolean = false,
  onLongClick: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val containerColor = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow
  val contentColor = if (isSelected) colors.onPrimaryContainer else colors.onSurface

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.largeIncreased)
      .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    shape = MaterialTheme.shapes.largeIncreased,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        FileThumbnailOrIcon(item = item, modifier = Modifier.size(48.dp))
        if (isSelectionMode) {
          SelectionCheckIndicator(isSelected = isSelected)
        } else {
          IconButton(onClick = onMoreClick, modifier = Modifier.size(32.dp)) {
            Icon(
              painter = painterResource(id = R.drawable.ic_files_more_vert),
              contentDescription = "More actions for ${item.name}",
              tint = colors.onSurfaceVariant,
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }
      Text(
        text = item.name,
        style = typography.titleSmallEmphasized,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "${formatByteSize(item.sizeBytes)} · $dateLabel",
        style = typography.bodySmall,
        color = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
        maxLines = 1,
      )
      item.badge?.let { badge -> SemanticFileBadgePill(badge = badge) }
    }
  }
}

@Composable
internal fun FileThumbnailOrIcon(
  item: FileEntryItem,
  modifier: Modifier = Modifier,
) {
  val isPreview = LocalInspectionMode.current
  val showAsyncImage = item.documentType == DocumentType.IMAGE && !isPreview && item.file.exists()
  if (showAsyncImage) {
    AsyncImage(
      model = item.file,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = modifier.clip(MaterialTheme.shapes.medium),
    )
  } else {
    FileTypeIconBadge(type = item.documentType, modifier = modifier)
  }
}

@Composable
internal fun FileTypeIconBadge(
  type: DocumentType,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val (iconRes, containerColor, iconTint) = when (type) {
    DocumentType.PDF -> Triple(R.drawable.ic_files_pdf, colors.tertiaryContainer, colors.onTertiaryContainer)
    DocumentType.IMAGE -> Triple(R.drawable.ic_files_image, colors.secondaryContainer, colors.onSecondaryContainer)
    DocumentType.DOCX -> Triple(R.drawable.ic_files_doc, colors.primaryContainer, colors.onPrimaryContainer)
    DocumentType.TEXT, DocumentType.MARKDOWN -> Triple(
      R.drawable.ic_files_doc,
      colors.surfaceContainerHigh,
      colors.onSurfaceVariant,
    )
    DocumentType.OTHER -> Triple(R.drawable.ic_files_doc, colors.surfaceContainerHigh, colors.onSurfaceVariant)
  }
  Box(
    modifier = modifier
      .clip(MaterialTheme.shapes.medium)
      .background(containerColor),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = painterResource(id = iconRes),
      contentDescription = null,
      tint = iconTint,
      modifier = Modifier.size(22.dp),
    )
  }
}

@Composable
internal fun SemanticFileBadgePill(
  badge: FileBadge,
  modifier: Modifier = Modifier,
) {
  val tone = when (badge.kind) {
    FileBadgeKind.DEADLINE -> SfmBadgeTone.Warning
    FileBadgeKind.DUPLICATE -> SfmBadgeTone.Error
  }
  SfmStatusBadge(modifier = modifier, tone = tone) {
    Text(
      text = badge.label,
      style = MaterialTheme.typography.labelSmallEmphasized,
      maxLines = 1,
    )
  }
}

@Composable
internal fun <T> BucketSummaryList(
  title: String,
  items: List<BucketSummary<T>>,
  labelOf: (T) -> String,
  iconOf: (T) -> Int,
  bottomContentPadding: PaddingValues,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item(key = "bucket_header") { SectionHeaderRow(title = title) }
    items(items, key = { labelOf(it.bucket) }) { summary ->
      val label = labelOf(summary.bucket)
      val countText = if (summary.fileCount == 1) "1 file" else "${summary.fileCount} files"
      Surface(
        onClick = { onSelect(summary.bucket) },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(MaterialTheme.shapes.medium)
              .background(colors.secondaryContainer),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              painter = painterResource(id = iconOf(summary.bucket)),
              contentDescription = null,
              tint = colors.onSecondaryContainer,
              modifier = Modifier.size(22.dp),
            )
          }
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = label, style = typography.titleMediumEmphasized)
            Text(
              text = "$countText · ${formatByteSize(summary.totalBytes)}",
              style = typography.bodySmall,
              color = colors.onSurfaceVariant,
            )
          }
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

@Composable
internal fun BucketDrilldownBar(
  backLabel: String,
  title: String,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
      Icon(
        painter = painterResource(id = R.drawable.ic_files_arrow_back),
        contentDescription = "Back to $backLabel",
        modifier = Modifier.size(20.dp),
      )
    }
    Text(text = backLabel, style = typography.labelLarge, color = colors.onSurfaceVariant)
    Icon(
      painter = painterResource(id = R.drawable.ic_files_chevron_right),
      contentDescription = null,
      tint = colors.onSurfaceVariant,
      modifier = Modifier.size(16.dp),
    )
    Text(text = title, style = typography.titleSmallEmphasized, color = colors.onSurface)
  }
}

@Composable
internal fun TrashLensList(
  trashedItems: List<TrashedEntryItem>,
  nowEpochMillis: Long,
  bottomContentPadding: PaddingValues,
  onEmptyTrashClick: () -> Unit,
  onRestoreClick: (TrashedEntryItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item(key = "trash_banner") {
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = "Items are permanently deleted after 30 days",
            style = typography.bodyMedium,
            modifier = Modifier.weight(1f),
          )
          SfmOutlinedButton(
            onClick = onEmptyTrashClick,
            enabled = trashedItems.isNotEmpty(),
            contentColor = colors.error,
            borderColor = if (trashedItems.isNotEmpty()) colors.error else colors.outlineVariant,
          ) {
            Text(text = "Empty Trash", style = typography.labelLargeEmphasized, maxLines = 1)
          }
        }
      }
    }
    if (trashedItems.isEmpty()) {
      item(key = "empty_trash") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_trash,
          title = "Trash is empty",
          subtitle = "Files and folders moved to Trash stay recoverable here for 30 days.",
        )
      }
    } else {
      items(trashedItems, key = { "${it.document.id.relativePath}:${it.document.trashedAtEpochMillis}" }) { entry ->
        TrashItemCard(entry = entry, nowEpochMillis = nowEpochMillis, onRestoreClick = { onRestoreClick(entry) })
      }
    }
  }
}

@Composable
private fun TrashItemCard(
  entry: TrashedEntryItem,
  nowEpochMillis: Long,
  onRestoreClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val deletedLabel = formatTrashDeletedAgo(entry.document.trashedAtEpochMillis, nowEpochMillis)
  val subtitle = if (entry.document.isDirectory) {
    if (entry.document.sizeBytes > 0L) {
      "Folder · ${formatByteSize(entry.document.sizeBytes)} · $deletedLabel"
    } else {
      "Folder · $deletedLabel"
    }
  } else {
    "${formatByteSize(entry.document.sizeBytes)} · $deletedLabel"
  }

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.surfaceContainerLow,
    contentColor = colors.onSurface,
  ) {
    Row(
      modifier = Modifier.padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (entry.document.isDirectory) {
        Box(
          modifier = Modifier
            .size(40.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(colors.tertiaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_folder),
            contentDescription = null,
            tint = colors.onTertiaryContainer,
            modifier = Modifier.size(22.dp),
          )
        }
      } else {
        FileTypeIconBadge(type = entry.documentType, modifier = Modifier.size(40.dp))
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = entry.document.displayName,
          style = typography.titleSmallEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitle,
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
        )
        SfmStatusBadge(tone = SfmBadgeTone.Neutral) {
          Text(
            text = "${entry.daysRemaining}d left",
            style = typography.labelSmallEmphasized,
          )
        }
      }
      SfmTonalButton(
        onClick = onRestoreClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
      ) {
        Text(
          text = "Restore",
          style = typography.labelLargeEmphasized,
        )
      }
    }
  }
}

@Composable
internal fun EmptyStateCard(
  @DrawableRes iconRes: Int,
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  SfmEmptyStateCard(
    icon = {
      Icon(
        painter = painterResource(id = iconRes),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(32.dp),
      )
    },
    title = { Text(text = title, style = typography.titleMediumEmphasized) },
    subtitle = { Text(text = subtitle, style = typography.bodyMedium, color = colors.onSurfaceVariant) },
    modifier = modifier.padding(vertical = 12.dp),
  )
}

internal fun typeBucketIcon(bucket: TypeBucket): Int = when (bucket) {
  TypeBucket.PDFS -> R.drawable.ic_files_pdf
  TypeBucket.IMAGES -> R.drawable.ic_files_image
  TypeBucket.WORD_DOCS -> R.drawable.ic_files_doc
  TypeBucket.TEXT_NOTES -> R.drawable.ic_files_doc
}
