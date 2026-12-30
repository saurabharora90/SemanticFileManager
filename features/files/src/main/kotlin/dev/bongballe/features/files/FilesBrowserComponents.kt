package dev.bongballe.features.files

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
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
  val motion = MaterialTheme.motionScheme
  val scrollState = rememberScrollState()
  val isPreview = LocalInspectionMode.current

  LaunchedEffect(breadcrumbs.size) {
    if (isPreview) scrollState.scrollTo(scrollState.maxValue) else scrollState.animateScrollTo(scrollState.maxValue)
  }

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
        .horizontalScroll(scrollState)
        .animateContentSize(motion.fastSpatialSpec()),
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
  listState: LazyListState = rememberLazyListState(),
) {
  val motion = MaterialTheme.motionScheme

  LazyColumn(
    state = listState,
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
      item(key = "header_folders") {
        SectionHeaderRow(
          title = "Folders",
          trailingContent = {
            SortOrderSelector(
              sortOrder = sortOrder,
              onSortSelect = onSortSelect,
            )
          },
          modifier = Modifier.animateItem(
            fadeInSpec = motion.defaultEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec(),
            fadeOutSpec = motion.defaultEffectsSpec(),
          ),
        )
      }
      if (viewMode == FilesViewMode.LIST) {
        items(folders, key = { "dir:${it.relativePath}" }) { folder ->
          FolderListRow(
            item = folder,
            nowEpochMillis = nowEpochMillis,
            isSelectionMode = isSelectionMode,
            isSelected = folder.relativePath in selectedPaths,
            onClick = { onFolderClick(folder) },
            onLongClick = { onItemLongClick(folder) },
            onMoreClick = { onMoreClick(folder) },
            modifier = Modifier.animateItem(
              fadeInSpec = motion.defaultEffectsSpec(),
              placementSpec = motion.defaultSpatialSpec(),
              fadeOutSpec = motion.defaultEffectsSpec(),
            ),
          )
        }
      } else {
        val folderRows = folders.chunked(2)
        items(folderRows, key = { pair -> "dir-grid:${pair.joinToString { it.relativePath }}" }) { pair ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Max)
              .animateItem(
                fadeInSpec = motion.defaultEffectsSpec(),
                placementSpec = motion.defaultSpatialSpec(),
                fadeOutSpec = motion.defaultEffectsSpec(),
              ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            pair.forEach { folder ->
              FolderGridCard(
                item = folder,
                nowEpochMillis = nowEpochMillis,
                isSelectionMode = isSelectionMode,
                isSelected = folder.relativePath in selectedPaths,
                onClick = { onFolderClick(folder) },
                onLongClick = { onItemLongClick(folder) },
                onMoreClick = { onMoreClick(folder) },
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
    if (files.isNotEmpty()) {
      item(key = "header_files") {
        SectionHeaderRow(
          title = "Files",
          trailingContent = if (folders.isEmpty()) {
            {
              SortOrderSelector(
                sortOrder = sortOrder,
                onSortSelect = onSortSelect,
              )
            }
          } else {
            null
          },
          modifier = Modifier
            .padding(top = if (folders.isNotEmpty()) 8.dp else 0.dp)
            .animateItem(
              fadeInSpec = motion.defaultEffectsSpec(),
              placementSpec = motion.defaultSpatialSpec(),
              fadeOutSpec = motion.defaultEffectsSpec(),
            ),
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
            modifier = Modifier.animateItem(
              fadeInSpec = motion.defaultEffectsSpec(),
              placementSpec = motion.defaultSpatialSpec(),
              fadeOutSpec = motion.defaultEffectsSpec(),
            ),
          )
        }
      } else {
        val rows = files.chunked(2)
        items(rows, key = { pair -> "grid:${pair.joinToString { it.relativePath }}" }) { pair ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Max)
              .animateItem(
                fadeInSpec = motion.defaultEffectsSpec(),
                placementSpec = motion.defaultSpatialSpec(),
                fadeOutSpec = motion.defaultEffectsSpec(),
              ),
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
          modifier = Modifier.animateItem(
            fadeInSpec = motion.defaultEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec(),
            fadeOutSpec = motion.defaultEffectsSpec(),
          ),
        )
      }
    }
  }
}

@Composable
internal fun SectionHeaderRow(
  title: String,
  modifier: Modifier = Modifier,
  trailingContent: (@Composable () -> Unit)? = null,
) {
  SfmSectionHeader(
    title = { SfmSectionHeaderDefaults.Title(title) },
    modifier = modifier,
    trailingContent = trailingContent,
  )
}

@Composable
private fun SortOrderSelector(
  sortOrder: FilesSortOrder,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = modifier) {
    Surface(
      onClick = { expanded = true },
      shape = CircleShape,
      color = colors.surfaceContainerHigh,
      contentColor = colors.onSurface,
    ) {
      Row(
        modifier = Modifier
          .animateContentSize(motion.fastSpatialSpec())
          .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_sort),
          contentDescription = null,
          modifier = Modifier.size(14.dp),
        )
        AnimatedContent(
          targetState = sortOrder,
          transitionSpec = { fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
          label = "sortLabel",
        ) { order ->
          Text(text = order.label, style = typography.labelMediumEmphasized)
        }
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

@Composable
private fun SelectionCheckIndicator(isSelected: Boolean) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val fillColor = animateColorAsState(
    targetValue = if (isSelected) colors.primary else Color.Transparent,
    animationSpec = motion.fastEffectsSpec(),
    label = "selectionCheckFill",
  )
  val borderColor = animateColorAsState(
    targetValue = if (isSelected) colors.primary else colors.outline,
    animationSpec = motion.fastEffectsSpec(),
    label = "selectionCheckBorder",
  )

  Box(
    modifier = Modifier
      .size(24.dp)
      .clip(CircleShape)
      .drawBehind {
        val strokeWidthPx = 2.dp.toPx()
        drawCircle(color = fillColor.value)
        drawCircle(
          color = borderColor.value,
          radius = (size.minDimension - strokeWidthPx) / 2f,
          style = Stroke(width = strokeWidthPx),
        )
      },
    contentAlignment = Alignment.Center,
  ) {
    AnimatedVisibility(
      visible = isSelected,
      enter = scaleIn(motion.fastSpatialSpec(), initialScale = 0.35f) + fadeIn(motion.fastEffectsSpec()),
      exit = scaleOut(motion.fastSpatialSpec(), targetScale = 0.35f) + fadeOut(motion.fastEffectsSpec()),
      label = "selectionCheckmark",
    ) {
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
  val motion = MaterialTheme.motionScheme
  val countLabel = item.childCount?.let { count -> if (count == 1) "1 item" else "$count items" }
  val sizeLabel = item.sizeBytes?.let(::formatByteSize)
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val subtitle = listOfNotNull(countLabel, sizeLabel, dateLabel).joinToString(" · ")
  val containerColor by animateColorAsState(
    targetValue = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderRowContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderRowContentColor",
  )
  val subtitleColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderRowSubtitleColor",
  )
  val folderTint by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.tertiary,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderRowIconTint",
  )
  val endPadding by animateDpAsState(
    targetValue = if (isSelectionMode) 14.dp else 2.dp,
    animationSpec = motion.fastSpatialSpec(),
    label = "folderRowEndPadding",
  )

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
      modifier = Modifier
        .padding(
          start = 12.dp,
          end = endPadding,
          top = 12.dp,
          bottom = 12.dp,
        )
        .defaultMinSize(minHeight = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AnimatedVisibility(
        visible = isSelectionMode,
        enter = fadeIn(motion.fastEffectsSpec()) +
          expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.Start) +
          scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f),
        exit = fadeOut(motion.fastEffectsSpec()) +
          shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.Start) +
          scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f),
        label = "folderSelectionCheck",
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          SelectionCheckIndicator(isSelected = isSelected)
          Spacer(modifier = Modifier.width(10.dp))
        }
      }
      Icon(
        painter = painterResource(id = R.drawable.ic_files_folder),
        contentDescription = null,
        tint = folderTint,
        modifier = Modifier.size(28.dp),
      )
      Spacer(modifier = Modifier.width(10.dp))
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
          color = subtitleColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      AnimatedVisibility(
        visible = !isSelectionMode,
        enter = fadeIn(motion.fastEffectsSpec()) +
          expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.End),
        exit = fadeOut(motion.fastEffectsSpec()) +
          shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.End),
        label = "folderTrailingActions",
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Spacer(modifier = Modifier.width(10.dp))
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderGridCard(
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
  val motion = MaterialTheme.motionScheme
  val countLabel = item.childCount?.let { count -> if (count == 1) "1 item" else "$count items" }
  val sizeLabel = item.sizeBytes?.let(::formatByteSize)
  val primaryMeta = listOfNotNull(countLabel, sizeLabel).joinToString(" · ")
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val containerColor by animateColorAsState(
    targetValue = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderGridContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderGridContentColor",
  )
  val subtitleColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderGridSubtitleColor",
  )
  val iconContainerColor by animateColorAsState(
    targetValue = if (isSelected) colors.primary.copy(alpha = 0.16f) else colors.tertiaryContainer,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderGridIconContainerColor",
  )
  val iconTint by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.onTertiaryContainer,
    animationSpec = motion.fastEffectsSpec(),
    label = "folderGridIconTint",
  )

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
        Box(
          modifier = Modifier
            .size(48.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(iconContainerColor),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_folder),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(26.dp),
          )
        }
        AnimatedContent(
          targetState = isSelectionMode,
          transitionSpec = {
            (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f)) togetherWith
              (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f))
          },
          label = "folderGridSelectionSlot",
        ) { selecting ->
          if (selecting) {
            Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
              SelectionCheckIndicator(isSelected = isSelected)
            }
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
      }
      Text(
        text = item.name,
        style = typography.titleSmallEmphasized,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (primaryMeta.isNotEmpty()) {
          Text(
            text = primaryMeta,
            style = typography.bodySmall,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = dateLabel,
          style = typography.bodySmall,
          color = subtitleColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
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
  val motion = MaterialTheme.motionScheme
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val subtitle = listOfNotNull(item.sizeBytes?.let(::formatByteSize), dateLabel).joinToString(" · ")
  val containerColor by animateColorAsState(
    targetValue = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow,
    animationSpec = motion.fastEffectsSpec(),
    label = "fileRowContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
    animationSpec = motion.fastEffectsSpec(),
    label = "fileRowContentColor",
  )
  val subtitleColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "fileRowSubtitleColor",
  )
  val endPadding by animateDpAsState(
    targetValue = if (isSelectionMode) 14.dp else 2.dp,
    animationSpec = motion.fastSpatialSpec(),
    label = "fileRowEndPadding",
  )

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
      modifier = Modifier
        .padding(
          start = 12.dp,
          end = endPadding,
          top = 12.dp,
          bottom = 12.dp,
        )
        .defaultMinSize(minHeight = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AnimatedVisibility(
        visible = isSelectionMode,
        enter = fadeIn(motion.fastEffectsSpec()) +
          expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.Start) +
          scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f),
        exit = fadeOut(motion.fastEffectsSpec()) +
          shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.Start) +
          scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f),
        label = "fileSelectionCheck",
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          SelectionCheckIndicator(isSelected = isSelected)
          Spacer(modifier = Modifier.width(10.dp))
        }
      }
      FileThumbnailOrIcon(item = item, modifier = Modifier.size(40.dp))
      Spacer(modifier = Modifier.width(10.dp))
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
          color = subtitleColor,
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
      AnimatedVisibility(
        visible = !isSelectionMode,
        enter = fadeIn(motion.fastEffectsSpec()) +
          expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.End),
        exit = fadeOut(motion.fastEffectsSpec()) +
          shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.End),
        label = "fileTrailingActions",
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          item.badge?.let { badge ->
            Spacer(modifier = Modifier.width(10.dp))
            SemanticFileBadgePill(badge = badge)
          }
          Spacer(modifier = Modifier.width(10.dp))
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
  val motion = MaterialTheme.motionScheme
  val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
  val containerColor by animateColorAsState(
    targetValue = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow,
    animationSpec = motion.fastEffectsSpec(),
    label = "gridCardContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
    animationSpec = motion.fastEffectsSpec(),
    label = "gridCardContentColor",
  )
  val subtitleColor by animateColorAsState(
    targetValue = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "gridCardSubtitleColor",
  )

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
        AnimatedContent(
          targetState = isSelectionMode,
          transitionSpec = {
            (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f)) togetherWith
              (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f))
          },
          label = "gridSelectionSlot",
        ) { selecting ->
          if (selecting) {
            Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
              SelectionCheckIndicator(isSelected = isSelected)
            }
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
      }
      Text(
        text = item.name,
        style = typography.titleSmallEmphasized,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = listOfNotNull(item.sizeBytes?.let(::formatByteSize), dateLabel).joinToString(" · "),
        style = typography.bodySmall,
        color = subtitleColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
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
  val colors = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.medium
  val isPreview = LocalInspectionMode.current
  val visualKind = remember(item.name, item.documentType) {
    FileVisualKind.resolve(item.name, item.documentType)
  }
  val sizeBytes = item.sizeBytes ?: 0L
  val fileExists = remember(item.file, item.lastModifiedEpochMillis, sizeBytes) {
    item.file.exists()
  }
  val showAsyncPreview = !isPreview && visualKind.supportsThumbnailPreview && fileExists
  var previewLoaded by remember(item.relativePath, item.lastModifiedEpochMillis, sizeBytes) {
    mutableStateOf(false)
  }
  val borderModifier = if (previewLoaded && visualKind.isDocumentPaperPreview) {
    Modifier.border(width = 1.dp, color = colors.outlineVariant.copy(alpha = 0.7f), shape = shape)
  } else {
    Modifier
  }

  Box(
    modifier = modifier
      .clip(shape)
      .then(borderModifier),
  ) {
    FileTypeIconBadge(
      type = item.documentType,
      fileName = item.name,
      modifier = Modifier.fillMaxSize(),
    )
    if (showAsyncPreview) {
      val context = LocalContext.current
      val request = remember(context, item.file, visualKind, item.lastModifiedEpochMillis, sizeBytes) {
        val data: Any = if (visualKind == FileVisualKind.IMAGE) {
          item.file
        } else {
          FilePreviewRequest(
            file = item.file,
            kind = visualKind,
            lastModifiedEpochMillis = item.lastModifiedEpochMillis,
            sizeBytes = sizeBytes,
          )
        }
        val cacheKey =
          "preview:${visualKind.name}:${item.file.absolutePath}:${item.lastModifiedEpochMillis}:$sizeBytes"
        ImageRequest.Builder(context)
          .data(data)
          .memoryCacheKey(cacheKey)
          .crossfade(true)
          .build()
      }
      AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { previewLoaded = true },
        onError = { previewLoaded = false },
        modifier = Modifier.fillMaxSize(),
      )
    }
    if (previewLoaded && visualKind == FileVisualKind.VIDEO) {
      Box(
        modifier = Modifier
          .align(Alignment.Center)
          .size(20.dp)
          .clip(CircleShape)
          .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_play),
          contentDescription = null,
          tint = Color.White,
          modifier = Modifier.size(12.dp),
        )
      }
    }
  }
}

@Composable
internal fun FileTypeIconBadge(
  type: DocumentType,
  modifier: Modifier = Modifier,
  fileName: String = "",
) {
  val colors = MaterialTheme.colorScheme
  val visualKind = remember(fileName, type) { FileVisualKind.resolve(fileName, type) }
  val (containerColor, iconTint) = when (visualKind) {
    FileVisualKind.PDF -> colors.tertiaryContainer to colors.onTertiaryContainer
    FileVisualKind.IMAGE -> colors.secondaryContainer to colors.onSecondaryContainer
    FileVisualKind.DOCX -> colors.primaryContainer to colors.onPrimaryContainer
    FileVisualKind.HTML -> colors.tertiaryContainer to colors.onTertiaryContainer
    FileVisualKind.TEXT -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    FileVisualKind.AUDIO -> colors.secondaryContainer to colors.onSecondaryContainer
    FileVisualKind.VIDEO -> colors.primaryContainer to colors.onPrimaryContainer
    FileVisualKind.ARCHIVE -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    FileVisualKind.OTHER -> colors.surfaceContainerHigh to colors.onSurfaceVariant
  }
  Box(
    modifier = modifier
      .clip(MaterialTheme.shapes.medium)
      .background(containerColor),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = painterResource(id = visualKind.iconRes),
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
  listState: LazyListState = rememberLazyListState(),
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme

  LazyColumn(
    state = listState,
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item(key = "bucket_header") {
      SectionHeaderRow(
        title = title,
        modifier = Modifier.animateItem(
          fadeInSpec = motion.defaultEffectsSpec(),
          placementSpec = motion.defaultSpatialSpec(),
          fadeOutSpec = motion.defaultEffectsSpec(),
        ),
      )
    }
    if (items.isEmpty()) {
      item(key = "empty_buckets") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_folder_outlined,
          title = "No files found",
          subtitle = "Files on your device will be grouped by type automatically.",
          modifier = Modifier.animateItem(
            fadeInSpec = motion.defaultEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec(),
            fadeOutSpec = motion.defaultEffectsSpec(),
          ),
        )
      }
    } else {
      items(items, key = { labelOf(it.bucket) }) { summary ->
        val label = labelOf(summary.bucket)
        val countText = if (summary.fileCount == 1) "1 file" else "${summary.fileCount} files"
        Surface(
          onClick = { onSelect(summary.bucket) },
          modifier = Modifier
            .fillMaxWidth()
            .animateItem(
              fadeInSpec = motion.defaultEffectsSpec(),
              placementSpec = motion.defaultSpatialSpec(),
              fadeOutSpec = motion.defaultEffectsSpec(),
            ),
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
  listState: LazyListState = rememberLazyListState(),
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val emptyTrashBorderColor by animateColorAsState(
    targetValue = if (trashedItems.isNotEmpty()) colors.error else colors.outlineVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "emptyTrashBorderColor",
  )

  LazyColumn(
    state = listState,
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
        modifier = Modifier
          .fillMaxWidth()
          .animateItem(
            fadeInSpec = motion.defaultEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec(),
            fadeOutSpec = motion.defaultEffectsSpec(),
          ),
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
            borderColor = emptyTrashBorderColor,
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
          modifier = Modifier.animateItem(
            fadeInSpec = motion.defaultEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec(),
            fadeOutSpec = motion.defaultEffectsSpec(),
          ),
        )
      }
    } else {
      items(trashedItems, key = { "${it.document.id.relativePath}:${it.document.trashedAtEpochMillis}" }) { entry ->
        TrashItemCard(
          entry = entry,
          nowEpochMillis = nowEpochMillis,
          onRestoreClick = { onRestoreClick(entry) },
          modifier = Modifier.animateItem(
            fadeInSpec = motion.defaultEffectsSpec(),
            placementSpec = motion.defaultSpatialSpec(),
            fadeOutSpec = motion.defaultEffectsSpec(),
          ),
        )
      }
    }
  }
}

@Composable
private fun TrashItemCard(
  entry: TrashedEntryItem,
  nowEpochMillis: Long,
  onRestoreClick: () -> Unit,
  modifier: Modifier = Modifier,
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
    modifier = modifier.fillMaxWidth(),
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
        FileTypeIconBadge(
          type = entry.documentType,
          fileName = entry.document.displayName,
          modifier = Modifier.size(40.dp),
        )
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

internal fun typeBucketIcon(bucket: FileTypeCategory): Int = bucket.iconRes
