package dev.bongballe.features.files

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import coil3.compose.AsyncImage
import dev.bongballe.libs.design.FileVisualKind
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmEmptyStateCard
import dev.bongballe.libs.design.SfmFileRowDefaults
import dev.bongballe.libs.design.SfmFileThumbnail
import dev.bongballe.libs.design.SfmFileTypeIconBadge
import dev.bongballe.libs.design.SfmGroupedCardDefaults
import dev.bongballe.libs.design.SfmListItemCard
import dev.bongballe.libs.design.SfmOutlinedButton
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.design.rememberFilePreviewRequest
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.libs.design.rememberLazyAnimatedDp
import dev.bongballe.libs.design.rememberLazyAnimatedFloat
import java.io.File
import kotlin.math.roundToInt
import dev.bongballe.libs.design.R as DesignR

private const val GRID_COLUMN_COUNT = 3
private val GRID_TILE_SPACING = 8.dp
private const val GRID_SELECTED_SCALE = 0.88f
private const val CACHE_TIER_GRID = "grid"

@Composable
internal fun BreadcrumbPillBar(
  breadcrumbs: List<BreadcrumbSegment>,
  onBreadcrumbClick: (File) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (breadcrumbs.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val scrollState = rememberScrollState()
  val isPreview = LocalInspectionMode.current
  val pathKey = breadcrumbs.lastOrNull()?.directory?.path.orEmpty()
  val isAtRoot = breadcrumbs.size <= 1
  val fadeColor = colors.surfaceContainer

  LaunchedEffect(pathKey, scrollState.maxValue) {
    val target = scrollState.maxValue
    if (target == Int.MAX_VALUE) return@LaunchedEffect
    if (isPreview) {
      scrollState.scrollTo(target)
    } else if (scrollState.value != target) {
      scrollState.animateScrollTo(
        value = target,
        animationSpec = motion.defaultSpatialSpec<Float>(),
      )
    }
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp)
      .height(40.dp),
    shape = CircleShape,
    color = fadeColor,
    contentColor = colors.onSurfaceVariant,
  ) {
    Row(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Surface(
        onClick = { onBreadcrumbClick(breadcrumbs.first().directory) },
        enabled = !isAtRoot,
        modifier = Modifier.size(32.dp),
        shape = CircleShape,
        color = if (isAtRoot) colors.primaryContainer else colors.surfaceContainerLowest.copy(alpha = 0.75f),
        contentColor = if (isAtRoot) colors.onPrimaryContainer else colors.onSurfaceVariant,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_home),
            contentDescription = "Internal storage root",
            modifier = Modifier.size(16.dp),
          )
        }
      }
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
          .drawWithCache {
            val fadeWidthPx = 24.dp.toPx().coerceAtMost(size.width / 2f)
            val isLtr = layoutDirection == LayoutDirection.Ltr
            val startFadeStartX = if (isLtr) 0f else size.width - fadeWidthPx
            val startFadeEndX = if (isLtr) fadeWidthPx else size.width
            val startFadeColors = if (isLtr) {
              listOf(fadeColor, Color.Transparent)
            } else {
              listOf(Color.Transparent, fadeColor)
            }
            val startFadeBrush = Brush.horizontalGradient(
              colors = startFadeColors,
              startX = startFadeStartX,
              endX = startFadeEndX,
            )
            val endFadeStartX = if (isLtr) size.width - fadeWidthPx else 0f
            val endFadeEndX = if (isLtr) size.width else fadeWidthPx
            val endFadeColors = if (isLtr) {
              listOf(Color.Transparent, fadeColor)
            } else {
              listOf(fadeColor, Color.Transparent)
            }
            val endFadeBrush = Brush.horizontalGradient(
              colors = endFadeColors,
              startX = endFadeStartX,
              endX = endFadeEndX,
            )
            val edgeSize = Size(width = fadeWidthPx, height = size.height)
            val startTopLeft = Offset(x = startFadeStartX, y = 0f)
            val endTopLeft = Offset(x = endFadeStartX, y = 0f)

            onDrawWithContent {
              drawContent()
              if (scrollState.canScrollBackward) {
                drawRect(brush = startFadeBrush, topLeft = startTopLeft, size = edgeSize)
              }
              if (scrollState.canScrollForward) {
                drawRect(brush = endFadeBrush, topLeft = endTopLeft, size = edgeSize)
              }
            }
          },
      ) {
        Row(
          modifier = Modifier
            .fillMaxSize()
            .horizontalScroll(scrollState)
            .padding(horizontal = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          breadcrumbs.forEachIndexed { index, segment ->
            val isLast = index == breadcrumbs.lastIndex
            Text(
              text = segment.label,
              style = if (isLast) typography.labelLargeEmphasized else typography.labelLarge,
              color = if (isLast) colors.primary else colors.onSurfaceVariant,
              maxLines = 1,
              modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = !isLast) { onBreadcrumbClick(segment.directory) }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            if (!isLast) {
              Icon(
                painter = painterResource(id = R.drawable.ic_files_chevron_right),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun InternalStorageSummaryCard(
  summary: StorageSummary,
  showPercentFooter: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val usedPercent = (summary.usedFraction * 100f).roundToInt()

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.largeIncreased,
    color = colors.surfaceContainerLow,
    contentColor = colors.onSurface,
    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier
            .size(36.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(colors.secondaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_storage),
            contentDescription = null,
            tint = colors.onSecondaryContainer,
            modifier = Modifier.size(18.dp),
          )
        }
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
          Text(
            text = "Internal storage",
            style = typography.titleSmallEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = summary.usageLabel,
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
          Text(
            text = summary.freeLabel,
            style = typography.labelMediumEmphasized,
            maxLines = 1,
          )
        }
      }
      LinearProgressIndicator(
        progress = { summary.usedFraction },
        modifier = Modifier
          .fillMaxWidth()
          .height(6.dp),
        color = colors.primary,
        trackColor = colors.surfaceContainerHigh,
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
      )
      if (showPercentFooter) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Indexed locally on device",
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
          )
          Text(
            text = "$usedPercent% used",
            style = typography.labelSmallEmphasized,
            color = colors.primary,
          )
        }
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
  onOpenFile: (FileEntryItem) -> Unit = {},
  onBadgeClick: (FileEntryItem) -> Unit = {},
  storageSummary: StorageSummary? = null,
  showSortSelector: Boolean = true,
  listState: LazyListState = rememberLazyListState(),
  gridState: LazyGridState = rememberLazyGridState(),
  isLoading: Boolean = false,
) {
  val context = LocalContext.current
  val isPreview = LocalInspectionMode.current

  when (viewMode) {
    FilesViewMode.LIST -> FoldersListLayout(
      folders = folders,
      files = files,
      sortOrder = sortOrder,
      selectedPaths = selectedPaths,
      isSelectionMode = isSelectionMode,
      nowEpochMillis = nowEpochMillis,
      bottomContentPadding = bottomContentPadding,
      storageSummary = storageSummary,
      showSortSelector = showSortSelector,
      listState = listState,
      isLoading = isLoading,
      context = context,
      isPreview = isPreview,
      onFolderClick = onFolderClick,
      onFileClick = onFileClick,
      onOpenFile = onOpenFile,
      onItemLongClick = onItemLongClick,
      onMoreClick = onMoreClick,
      onSortSelect = onSortSelect,
      onBadgeClick = onBadgeClick,
      modifier = modifier,
    )
    FilesViewMode.GRID -> FoldersGridLayout(
      folders = folders,
      files = files,
      sortOrder = sortOrder,
      selectedPaths = selectedPaths,
      isSelectionMode = isSelectionMode,
      bottomContentPadding = bottomContentPadding,
      storageSummary = storageSummary,
      showSortSelector = showSortSelector,
      gridState = gridState,
      isLoading = isLoading,
      context = context,
      isPreview = isPreview,
      onFolderClick = onFolderClick,
      onFileClick = onFileClick,
      onItemLongClick = onItemLongClick,
      onSortSelect = onSortSelect,
      onBadgeClick = onBadgeClick,
      modifier = modifier,
    )
  }
}

@Composable
private fun FoldersListLayout(
  folders: List<FileEntryItem>,
  files: List<FileEntryItem>,
  sortOrder: FilesSortOrder,
  selectedPaths: Set<String>,
  isSelectionMode: Boolean,
  nowEpochMillis: Long,
  bottomContentPadding: PaddingValues,
  storageSummary: StorageSummary?,
  showSortSelector: Boolean,
  listState: LazyListState,
  isLoading: Boolean,
  context: Context,
  isPreview: Boolean,
  onFolderClick: (FileEntryItem) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onOpenFile: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  onBadgeClick: (FileEntryItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val motion = MaterialTheme.motionScheme
  val density = LocalDensity.current
  val thumbnailSizePx = remember(density) { with(density) { 40.dp.roundToPx() } }
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }

  LazyColumn(
    state = listState,
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    if (storageSummary != null) {
      item(key = "storage_summary", contentType = "storage_summary") {
        InternalStorageSummaryCard(
          summary = storageSummary,
          showPercentFooter = false,
          modifier = Modifier
            .padding(bottom = 8.dp)
            .animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
        )
      }
    }
    if (folders.isNotEmpty()) {
      item(key = "header_folders", contentType = "section_header") {
        SectionHeaderRow(
          title = "Folders",
          trailingContent = if (showSortSelector) {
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
            .padding(bottom = 4.dp)
            .animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
        )
      }
      itemsIndexed(
        items = folders,
        key = { _, folder -> "dir:${folder.relativePath}" },
        contentType = { _, _ -> "folder_row" },
      ) { index, folder ->
        FolderListRow(
          item = folder,
          nowEpochMillis = nowEpochMillis,
          isSelectionMode = isSelectionMode,
          isSelected = folder.relativePath in selectedPaths,
          shape = SfmGroupedCardDefaults.itemShape(index, folders.size),
          onClick = { onFolderClick(folder) },
          onLongClick = { onItemLongClick(folder) },
          onMoreClick = { onMoreClick(folder) },
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
        )
      }
    }
    if (files.isNotEmpty()) {
      item(key = "header_files", contentType = "section_header") {
        SectionHeaderRow(
          title = "Files",
          trailingContent = if (showSortSelector && folders.isEmpty()) {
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
            .padding(top = if (folders.isEmpty()) 0.dp else 12.dp, bottom = 4.dp)
            .animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
        )
      }
      itemsIndexed(
        items = files,
        key = { _, file -> "file:${file.relativePath}" },
        contentType = { _, _ -> "file_row" },
      ) { index, file ->
        FileListRow(
          item = file,
          nowEpochMillis = nowEpochMillis,
          isSelectionMode = isSelectionMode,
          isSelected = file.relativePath in selectedPaths,
          shape = SfmGroupedCardDefaults.itemShape(index, files.size),
          onClick = { onFileClick(file) },
          onOpenClick = { onOpenFile(file) },
          onLongClick = { onItemLongClick(file) },
          onMoreClick = { onMoreClick(file) },
          onBadgeClick = { onBadgeClick(file) },
          context = context,
          thumbnailSizePx = thumbnailSizePx,
          isPreview = isPreview,
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
        )
      }
    }
    if (!isLoading && folders.isEmpty() && files.isEmpty()) {
      item(key = "empty_folder", contentType = "empty_state") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_folder_outlined,
          title = "This folder is empty",
          subtitle = "Documents and screenshots added here will show up automatically.",
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
        )
      }
    }
  }
}

@Composable
private fun FoldersGridLayout(
  folders: List<FileEntryItem>,
  files: List<FileEntryItem>,
  sortOrder: FilesSortOrder,
  selectedPaths: Set<String>,
  isSelectionMode: Boolean,
  bottomContentPadding: PaddingValues,
  storageSummary: StorageSummary?,
  showSortSelector: Boolean,
  gridState: LazyGridState,
  isLoading: Boolean,
  context: Context,
  isPreview: Boolean,
  onFolderClick: (FileEntryItem) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onItemLongClick: (FileEntryItem) -> Unit,
  onSortSelect: (FilesSortOrder) -> Unit,
  onBadgeClick: (FileEntryItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val motion = MaterialTheme.motionScheme
  val fadeInSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val fadeOutSpec = remember(motion) { motion.fastEffectsSpec<Float>() }
  val placementSpec = remember {
    spring(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessMediumLow,
      visibilityThreshold = IntOffset.VisibilityThreshold,
    )
  }

  LazyVerticalGrid(
    columns = GridCells.Fixed(GRID_COLUMN_COUNT),
    state = gridState,
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(GRID_TILE_SPACING),
    horizontalArrangement = Arrangement.spacedBy(GRID_TILE_SPACING),
  ) {
    if (storageSummary != null) {
      item(
        key = "storage_summary",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "storage_summary",
      ) {
        InternalStorageSummaryCard(
          summary = storageSummary,
          showPercentFooter = false,
          modifier = Modifier
            .padding(bottom = 8.dp)
            .animateItem(
              fadeInSpec = fadeInSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeOutSpec,
            ),
        )
      }
    }
    if (folders.isNotEmpty()) {
      item(
        key = "header_folders",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "section_header",
      ) {
        SectionHeaderRow(
          title = "Folders",
          trailingContent = if (showSortSelector) {
            {
              SortOrderSelector(
                sortOrder = sortOrder,
                onSortSelect = onSortSelect,
              )
            }
          } else {
            null
          },
          modifier = Modifier.animateItem(
            fadeInSpec = fadeInSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeOutSpec,
          ),
        )
      }
      items(
        items = folders,
        key = { folder -> "dir:${folder.relativePath}" },
        contentType = { "folder_grid_tile" },
      ) { folder ->
        FolderGridCard(
          item = folder,
          onClick = { onFolderClick(folder) },
          isSelectionMode = isSelectionMode,
          isSelected = folder.relativePath in selectedPaths,
          onLongClick = { onItemLongClick(folder) },
          modifier = Modifier.animateItem(
            fadeInSpec = fadeInSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeOutSpec,
          ),
        )
      }
    }
    if (files.isNotEmpty()) {
      item(
        key = "header_files",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "section_header",
      ) {
        SectionHeaderRow(
          title = "Files",
          trailingContent = if (showSortSelector && folders.isEmpty()) {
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
            .padding(top = if (folders.isEmpty()) 0.dp else 8.dp)
            .animateItem(
              fadeInSpec = fadeInSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeOutSpec,
            ),
        )
      }
      items(
        items = files,
        key = { file -> "file:${file.relativePath}" },
        contentType = { "file_grid_tile" },
      ) { file ->
        FileGridCard(
          item = file,
          isSelectionMode = isSelectionMode,
          isSelected = file.relativePath in selectedPaths,
          context = context,
          isPreview = isPreview,
          onClick = { onFileClick(file) },
          onLongClick = { onItemLongClick(file) },
          onBadgeClick = { onBadgeClick(file) },
          modifier = Modifier.animateItem(
            fadeInSpec = fadeInSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeOutSpec,
          ),
        )
      }
    }
    if (!isLoading && folders.isEmpty() && files.isEmpty()) {
      item(
        key = "empty_folder",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "empty_state",
      ) {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_folder_outlined,
          title = "This folder is empty",
          subtitle = "Documents and screenshots added here will show up automatically.",
          modifier = Modifier.animateItem(
            fadeInSpec = fadeInSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeOutSpec,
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
    SortOrderDropdownMenu(
      expanded = expanded,
      sortOrder = sortOrder,
      onSortSelect = { order ->
        expanded = false
        onSortSelect(order)
      },
      onDismissRequest = { expanded = false },
    )
  }
}

@Composable
internal fun SortIconButton(
  sortOrder: FilesSortOrder,
  onSortSelect: (FilesSortOrder) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  Box(modifier = modifier) {
    IconButton(
      onClick = { expanded = true },
      modifier = Modifier.size(44.dp),
    ) {
      Icon(
        painter = painterResource(id = R.drawable.ic_files_sort),
        contentDescription = "Sort by ${sortOrder.label}",
        modifier = Modifier.size(20.dp),
      )
    }
    SortOrderDropdownMenu(
      expanded = expanded,
      sortOrder = sortOrder,
      onSortSelect = { order ->
        expanded = false
        onSortSelect(order)
      },
      onDismissRequest = { expanded = false },
    )
  }
}

@Composable
private fun SortOrderDropdownMenu(
  expanded: Boolean,
  sortOrder: FilesSortOrder,
  onSortSelect: (FilesSortOrder) -> Unit,
  onDismissRequest: () -> Unit,
) {
  DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest) {
    FilesSortOrder.entries.forEach { order ->
      DropdownMenuItem(
        text = { Text(order.label) },
        onClick = { onSortSelect(order) },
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

@Composable
internal fun SelectionCheckIndicator(
  isSelected: Boolean,
  unselectedFillColor: Color = Color.Transparent,
  unselectedBorderColor: Color = MaterialTheme.colorScheme.outline,
  selectedBorderColor: Color = MaterialTheme.colorScheme.primary,
  contentDescription: String? = "Selected",
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val fillColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.primary else unselectedFillColor,
    animationSpec = motion.fastEffectsSpec(),
  )
  val borderColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) selectedBorderColor else unselectedBorderColor,
    animationSpec = motion.fastEffectsSpec(),
  )

  Box(
    modifier = Modifier
      .size(24.dp)
      .clip(CircleShape)
      .drawWithCache {
        val strokeWidthPx = 2.dp.toPx()
        val stroke = Stroke(width = strokeWidthPx)
        val strokeRadius = (size.minDimension - strokeWidthPx) / 2f
        onDrawBehind {
          drawCircle(color = fillColor.value)
          drawCircle(
            color = borderColor.value,
            radius = strokeRadius,
            style = stroke,
          )
        }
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
        contentDescription = contentDescription,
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
  shape: Shape = MaterialTheme.shapes.large,
  isSelectionMode: Boolean = false,
  isSelected: Boolean = false,
  onLongClick: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val subtitle = remember(item.childCount, item.sizeBytes, item.lastModifiedEpochMillis, nowEpochMillis) {
    val countLabel = item.childCount?.let { count -> if (count == 1) "1 item" else "$count items" }
    val sizeLabel = item.sizeBytes?.let(::formatByteSize)
    val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
    listOfNotNull(countLabel, sizeLabel, dateLabel).joinToString(" · ")
  }
  val containerColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow,
    animationSpec = motion.fastEffectsSpec(),
  )
  val contentColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
    animationSpec = motion.fastEffectsSpec(),
  )
  val subtitleColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
  )
  val folderTint = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.onPrimaryContainer else colors.tertiary,
    animationSpec = motion.fastEffectsSpec(),
  )
  val extraEndPadding = rememberLazyAnimatedDp(
    targetValue = if (isSelectionMode) 12.dp else 0.dp,
    animationSpec = motion.fastSpatialSpec(),
  )

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .drawBehind { drawRect(color = containerColor.value) }
      .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    shape = shape,
    color = Color.Transparent,
    contentColor = contentColor.value,
  ) {
    Row(
      modifier = Modifier
        .layout { measurable, constraints ->
          val extraEndPx = extraEndPadding.value.roundToPx().coerceAtLeast(0)
          val placeable = measurable.measure(constraints.offset(horizontal = -extraEndPx))
          val width = constraints.constrainWidth(placeable.width + extraEndPx)
          layout(width, placeable.height) {
            placeable.placeRelative(x = 0, y = 0)
          }
        }
        .padding(
          start = 12.dp,
          end = 2.dp,
          top = 6.dp,
          bottom = 6.dp,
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
        tint = folderTint.value,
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
          color = subtitleColor.value,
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
private fun GridTileFrame(
  isSelectionMode: Boolean,
  isSelected: Boolean,
  useDarkOverlayCheck: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val outerShape = MaterialTheme.shapes.large
  val innerShape = MaterialTheme.shapes.medium
  val frameColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.primaryContainer else Color.Transparent,
    animationSpec = motion.fastEffectsSpec(),
  )
  val contentScale = rememberLazyAnimatedFloat(
    targetValue = if (isSelected) GRID_SELECTED_SCALE else 1f,
    animationSpec = motion.fastSpatialSpec(),
  )
  val borderModifier = if (isSelected) {
    Modifier.border(width = 1.5.dp, color = colors.primary, shape = outerShape)
  } else {
    Modifier
  }

  Box(
    modifier = modifier
      .aspectRatio(1f)
      .clip(outerShape)
      .drawBehind { drawRect(color = frameColor.value) }
      .then(borderModifier)
      .combinedClickable(onClick = onClick, onLongClick = onLongClick),
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
          val scale = contentScale.value
          scaleX = scale
          scaleY = scale
          shape = if (isSelected) innerShape else outerShape
          clip = true
        },
      content = content,
    )
    AnimatedVisibility(
      visible = isSelectionMode,
      enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f),
      exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f),
      modifier = Modifier
        .align(Alignment.TopStart)
        .padding(6.dp),
      label = "gridSelectionCheck",
    ) {
      SelectionCheckIndicator(
        isSelected = isSelected,
        unselectedFillColor = if (useDarkOverlayCheck) {
          Color.Black.copy(alpha = 0.28f)
        } else {
          colors.surfaceContainerLowest.copy(alpha = 0.85f)
        },
        unselectedBorderColor = if (useDarkOverlayCheck) Color.White else colors.outline,
        selectedBorderColor = colors.surfaceContainerLowest,
      )
    }
  }
}

@Composable
internal fun FolderGridCard(
  item: FileEntryItem,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isSelectionMode: Boolean = false,
  isSelected: Boolean = false,
  onLongClick: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val countLabel = item.childCount?.let { count -> if (count == 1) "1 item" else "$count items" }
  val sizeLabel = item.sizeBytes?.let(::formatByteSize)

  GridTileFrame(
    isSelectionMode = isSelectionMode,
    isSelected = isSelected,
    useDarkOverlayCheck = false,
    onClick = onClick,
    onLongClick = onLongClick,
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .background(colors.surfaceContainerLow)
        .padding(horizontal = 8.dp, vertical = 7.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 16.dp)
          .padding(start = if (isSelectionMode) 28.dp else 0.dp),
        horizontalArrangement = Arrangement.End,
      ) {
        if (sizeLabel != null) {
          Text(
            text = sizeLabel,
            style = typography.labelSmallEmphasized,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_folder),
          contentDescription = null,
          tint = colors.tertiary,
          modifier = Modifier.size(36.dp),
        )
      }
      Column(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = item.name,
          style = typography.labelMediumEmphasized,
          color = colors.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (countLabel != null) {
          Text(
            text = countLabel,
            style = typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
internal fun FileListRow(
  item: FileEntryItem,
  nowEpochMillis: Long,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  modifier: Modifier = Modifier,
  shape: Shape = MaterialTheme.shapes.large,
  isSelectionMode: Boolean = false,
  isSelected: Boolean = false,
  onOpenClick: (() -> Unit)? = null,
  onLongClick: () -> Unit = {},
  onBadgeClick: (() -> Unit)? = null,
  showParentPill: Boolean = false,
  context: Context = LocalContext.current,
  thumbnailSizePx: Int? = null,
  isPreview: Boolean = LocalInspectionMode.current,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val subtitle = remember(item.sizeBytes, item.lastModifiedEpochMillis, nowEpochMillis) {
    val dateLabel = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)
    listOfNotNull(item.sizeBytes?.let(::formatByteSize), dateLabel).joinToString(" · ")
  }
  val containerColor = if (isSelected) colors.primaryContainer else colors.surfaceContainerLow
  val contentColor = if (isSelected) colors.onPrimaryContainer else colors.onSurface
  val subtitleColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
  )

  SfmListItemCard(
    modifier = modifier,
    onClick = onClick,
    onLongClick = onLongClick,
    selected = isSelected,
    shape = shape,
    containerColor = containerColor,
    contentColor = contentColor,
    contentPadding = PaddingValues(start = 12.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
    minHeight = 60.dp,
    leadingContent = {
      Row(verticalAlignment = Alignment.CenterVertically) {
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
        SfmFileThumbnail(
          file = item.file,
          displayName = item.name,
          documentType = item.documentType,
          lastModifiedEpochMillis = item.lastModifiedEpochMillis,
          sizeBytes = item.sizeBytes ?: 0L,
          isPreview = isPreview,
          context = context,
          targetSizePx = thumbnailSizePx,
          onClick = if (isSelectionMode) onOpenClick else null,
          modifier = Modifier.size(40.dp),
        )
      }
    },
    headlineContent = {
      SfmFileRowDefaults.Title(text = item.name)
    },
    supportingContent = {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = subtitle,
          style = typography.bodySmall,
          color = subtitleColor.value,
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
    },
    trailingContent = {
      Row(verticalAlignment = Alignment.CenterVertically) {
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
              SemanticFileBadgePill(
                badge = badge,
                onClick = if (!isSelectionMode) onBadgeClick else null,
              )
              Spacer(modifier = Modifier.width(6.dp))
            }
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
    },
  )
}

@Composable
internal fun FileGridCard(
  item: FileEntryItem,
  isSelectionMode: Boolean,
  isSelected: Boolean,
  context: Context,
  isPreview: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
  onBadgeClick: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val outerShape = MaterialTheme.shapes.large
  val visualKind = remember(item.name, item.documentType) {
    FileVisualKind.resolve(item.name, item.documentType)
  }
  val sizeBytes = item.sizeBytes ?: 0L
  val showAsyncPreview = !isPreview && visualKind.supportsThumbnailPreview
  var previewLoaded by remember(item.relativePath, item.lastModifiedEpochMillis, sizeBytes) {
    mutableStateOf(false)
  }
  val showFileName = !previewLoaded || (visualKind != FileVisualKind.IMAGE && visualKind != FileVisualKind.VIDEO)
  val hasBottomOverlay = showFileName || item.badge != null
  val paperBorderModifier = if (previewLoaded && visualKind.isDocumentPaperPreview && !isSelected) {
    Modifier.border(width = 1.dp, color = colors.outlineVariant.copy(alpha = 0.6f), shape = outerShape)
  } else {
    Modifier
  }

  GridTileFrame(
    isSelectionMode = isSelectionMode,
    isSelected = isSelected,
    useDarkOverlayCheck = previewLoaded,
    onClick = onClick,
    onLongClick = onLongClick,
    modifier = modifier,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(colors.surfaceContainerLow)
        .then(paperBorderModifier),
    ) {
      if (showAsyncPreview) {
        val request = rememberFilePreviewRequest(
          context = context,
          file = item.file,
          visualKind = visualKind,
          lastModifiedEpochMillis = item.lastModifiedEpochMillis,
          sizeBytes = sizeBytes,
          cacheTier = CACHE_TIER_GRID,
        )
        AsyncImage(
          model = request,
          contentDescription = if (showFileName) null else item.name,
          contentScale = ContentScale.Crop,
          alignment = if (visualKind.isDocumentPaperPreview) Alignment.TopCenter else Alignment.Center,
          onSuccess = { previewLoaded = true },
          onError = { previewLoaded = false },
          modifier = Modifier.fillMaxSize(),
        )
      }
      if (previewLoaded) {
        GridPreviewScrim(includeBottomScrim = hasBottomOverlay)
      }
      if (previewLoaded && visualKind == FileVisualKind.VIDEO) {
        Box(
          modifier = Modifier
            .align(Alignment.Center)
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.92f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_play),
            contentDescription = null,
            tint = colors.onSurface,
            modifier = Modifier.size(20.dp),
          )
        }
      }
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 8.dp, vertical = 7.dp),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 16.dp)
            .padding(start = if (isSelectionMode) 28.dp else 0.dp),
          horizontalArrangement = Arrangement.End,
        ) {
          item.sizeBytes?.let { bytes ->
            Text(
              text = formatByteSize(bytes),
              style = typography.labelSmallEmphasized,
              color = if (previewLoaded) Color.White else colors.onSurfaceVariant,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentAlignment = Alignment.Center,
        ) {
          if (!previewLoaded) {
            SfmFileTypeIconBadge(
              type = item.documentType,
              fileName = item.name,
              modifier = Modifier.size(40.dp),
            )
          }
        }
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          item.badge?.let { badge ->
            GridSemanticBadgePill(
              badge = badge,
              onClick = if (!isSelectionMode) onBadgeClick else null,
            )
          }
          if (showFileName) {
            Text(
              text = item.name,
              style = typography.labelMediumEmphasized,
              color = if (previewLoaded) Color.White else colors.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun GridPreviewScrim(
  includeBottomScrim: Boolean,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .fillMaxSize()
      .drawWithCache {
        val topBrush = Brush.verticalGradient(
          0.0f to Color.Black.copy(alpha = 0.60f),
          0.20f to Color.Black.copy(alpha = 0.24f),
          0.40f to Color.Black.copy(alpha = 0.0f),
        )
        val bottomBrush = if (includeBottomScrim) {
          Brush.verticalGradient(
            0.52f to Color.Black.copy(alpha = 0.0f),
            0.76f to Color.Black.copy(alpha = 0.28f),
            1.0f to Color.Black.copy(alpha = 0.72f),
          )
        } else {
          null
        }
        onDrawBehind {
          drawRect(brush = topBrush)
          if (bottomBrush != null) {
            drawRect(brush = bottomBrush)
          }
        }
      },
  )
}

@Composable
private fun GridSemanticBadgePill(
  badge: FileBadge,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val containerColor = when (badge.kind) {
    FileBadgeKind.DEADLINE -> colors.tertiaryContainer
    FileBadgeKind.DUPLICATE -> colors.error
  }
  val contentColor = when (badge.kind) {
    FileBadgeKind.DEADLINE -> colors.onTertiaryContainer
    FileBadgeKind.DUPLICATE -> colors.onError
  }
  val clickModifier = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
  Surface(
    modifier = modifier,
    shape = CircleShape,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Text(
      text = badge.label,
      style = MaterialTheme.typography.labelSmallEmphasized,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = clickModifier.padding(horizontal = 7.dp, vertical = 2.dp),
    )
  }
}

@Composable
internal fun SemanticFileBadgePill(
  badge: FileBadge,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
) {
  val tone = when (badge.kind) {
    FileBadgeKind.DEADLINE -> SfmBadgeTone.Warning
    FileBadgeKind.DUPLICATE -> SfmBadgeTone.Error
  }
  SfmStatusBadge(modifier = modifier, tone = tone, onClick = onClick) {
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
  storageSummary: StorageSummary? = null,
  listState: LazyListState = rememberLazyListState(),
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }

  LazyColumn(
    state = listState,
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    if (storageSummary != null) {
      item(key = "types_storage_summary", contentType = "storage_summary") {
        InternalStorageSummaryCard(
          summary = storageSummary,
          showPercentFooter = true,
          modifier = Modifier
            .padding(bottom = 10.dp)
            .animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
        )
      }
    }
    item(key = "bucket_header", contentType = "section_header") {
      SectionHeaderRow(
        title = title,
        modifier = Modifier
          .padding(bottom = 4.dp)
          .animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
      )
    }
    if (items.isEmpty()) {
      item(key = "empty_buckets", contentType = "empty_state") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_folder_outlined,
          title = "No files found",
          subtitle = "Files on your device will be grouped by type automatically.",
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
        )
      }
    } else {
      itemsIndexed(
        items,
        key = { _, summary -> labelOf(summary.bucket) },
        contentType = { _, _ -> "bucket_row" },
      ) { index, summary ->
        val label = labelOf(summary.bucket)
        val countText = if (summary.fileCount == 1) "1 file" else "${summary.fileCount} files"
        Surface(
          onClick = { onSelect(summary.bucket) },
          modifier = Modifier
            .fillMaxWidth()
            .animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
          shape = SfmGroupedCardDefaults.itemShape(index, items.size),
          color = colors.surfaceContainerLow,
          contentColor = colors.onSurface,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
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
  enabled: Boolean = true,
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
    IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.size(36.dp)) {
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
  val motion = MaterialTheme.motionScheme
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }

  LazyColumn(
    state = listState,
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = 4.dp,
      bottom = bottomContentPadding.calculateBottomPadding() + 16.dp,
    ),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    item(key = "trash_banner", contentType = "trash_banner") {
      TrashRetentionBanner(
        hasItems = trashedItems.isNotEmpty(),
        onEmptyTrashClick = onEmptyTrashClick,
        modifier = Modifier
          .padding(bottom = 10.dp)
          .animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
      )
    }
    if (trashedItems.isEmpty()) {
      item(key = "empty_trash", contentType = "empty_state") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_trash,
          title = "Trash is empty",
          subtitle = "Files and folders you move to Trash stay here for 30 days.",
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
        )
      }
    } else {
      itemsIndexed(
        trashedItems,
        key = { _, entry -> "${entry.document.id.relativePath}:${entry.document.trashedAtEpochMillis}" },
        contentType = { _, _ -> "trash_item" },
      ) { index, entry ->
        TrashItemCard(
          entry = entry,
          nowEpochMillis = nowEpochMillis,
          shape = SfmGroupedCardDefaults.itemShape(index, trashedItems.size),
          onRestoreClick = { onRestoreClick(entry) },
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
        )
      }
    }
  }
}

@Composable
private fun TrashRetentionBanner(
  hasItems: Boolean,
  onEmptyTrashClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val emptyTrashBorderColor = rememberLazyAnimatedColor(
    targetValue = if (hasItems) colors.error else colors.outlineVariant,
    animationSpec = motion.fastEffectsSpec(),
  )

  Surface(
    modifier = modifier.fillMaxWidth(),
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
        enabled = hasItems,
        contentColor = colors.error,
        borderColor = emptyTrashBorderColor.value,
      ) {
        Text(text = "Empty Trash", style = typography.labelLargeEmphasized, maxLines = 1)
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
  shape: Shape = MaterialTheme.shapes.extraLarge,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val subtitle = remember(
    entry.document.isDirectory,
    entry.document.sizeBytes,
    entry.document.trashedAtEpochMillis,
    nowEpochMillis,
  ) {
    val deletedLabel = formatTrashDeletedAgo(entry.document.trashedAtEpochMillis, nowEpochMillis)
    if (entry.document.isDirectory) {
      if (entry.document.sizeBytes > 0L) {
        "Folder · ${formatByteSize(entry.document.sizeBytes)} · $deletedLabel"
      } else {
        "Folder · $deletedLabel"
      }
    } else {
      "${formatByteSize(entry.document.sizeBytes)} · $deletedLabel"
    }
  }

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = shape,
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
        SfmFileTypeIconBadge(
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
