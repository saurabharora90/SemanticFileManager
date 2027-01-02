package dev.bongballe.features.files

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmChipRow
import dev.bongballe.libs.design.SfmCommandBar
import dev.bongballe.libs.design.SfmCommandBarDefaults
import dev.bongballe.libs.design.SfmFilterChip
import dev.bongballe.libs.design.SfmFilterChipDefaults
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.libs.model.IndexProgress

@Composable
internal fun DossiersLensContent(
  dossiers: List<DossierCardUiModel>,
  bottomContentPadding: PaddingValues,
  onDossierClick: (DossierCardUiModel) -> Unit,
  modifier: Modifier = Modifier,
  listState: LazyListState = rememberLazyListState(),
  indexProgress: IndexProgress = IndexProgress.Idle,
  sharedTransitionScope: SharedTransitionScope? = null,
  animatedVisibilityScope: AnimatedVisibilityScope? = null,
  returningDossierId: String? = null,
  onMergeClick: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }
  val restDossiers = remember(dossiers) { dossiers.drop(1) }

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
    if (dossiers.isEmpty()) {
      val emptyContentType = if (indexProgress is IndexProgress.Scanning || indexProgress is IndexProgress.Indexing) {
        "indexing_card"
      } else {
        "empty_state"
      }
      item(key = "empty_dossiers", contentType = emptyContentType) {
        if (indexProgress is IndexProgress.Scanning || indexProgress is IndexProgress.Indexing) {
          DossiersIndexingCard(
            progress = indexProgress,
            modifier = Modifier.animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
          )
        } else {
          EmptyStateCard(
            iconRes = R.drawable.ic_files_dossier,
            title = "No collections yet",
            subtitle = "Add files from any file's menu, or wait for your files to be grouped automatically.",
            modifier = Modifier.animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
          )
        }
      }
    } else {
      if (dossiers.size >= 2) {
        item(key = "dossiers_header", contentType = "section_header") {
          SectionHeaderRow(
            title = "${dossiers.size} collections",
            modifier = Modifier.animateItem(
              fadeInSpec = fadeSpec,
              placementSpec = placementSpec,
              fadeOutSpec = fadeSpec,
            ),
            trailingContent = {
              DossiersMergePillButton(onClick = onMergeClick)
            },
          )
        }
      }
      val featured = dossiers.first()
      item(key = "featured:${featured.id}", contentType = "featured_dossier") {
        FeaturedDossierCard(
          dossier = featured,
          onClick = { onDossierClick(featured) },
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
          sharedTransitionScope = sharedTransitionScope,
          animatedVisibilityScope = animatedVisibilityScope,
          returningDossierId = returningDossierId,
        )
      }
      items(
        count = (restDossiers.size + 1) / 2,
        key = { rowIndex ->
          val left = restDossiers[rowIndex * 2]
          val right = restDossiers.getOrNull(rowIndex * 2 + 1)
          if (right != null) "row:${left.id}:${right.id}" else "row:${left.id}"
        },
        contentType = { rowIndex ->
          if (restDossiers.getOrNull(rowIndex * 2 + 1) == null) "single_dossier_row" else "pair_dossier_row"
        },
      ) { rowIndex ->
        val left = restDossiers[rowIndex * 2]
        val right = restDossiers.getOrNull(rowIndex * 2 + 1)
        val itemModifier = Modifier.animateItem(
          fadeInSpec = fadeSpec,
          placementSpec = placementSpec,
          fadeOutSpec = fadeSpec,
        )
        if (right == null) {
          CompactDossierCard(
            dossier = left,
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
            onClick = { onDossierClick(left) },
            modifier = itemModifier,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
            returningDossierId = returningDossierId,
          )
        } else {
          Row(
            modifier = itemModifier
              .fillMaxWidth()
              .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            for (columnIndex in 0..1) {
              val dossier = if (columnIndex == 0) left else right
              val dossierIndex = 1 + rowIndex * 2 + columnIndex
              val colorIndex = (columnIndex + dossierIndex) % 3
              val containerColor = when (colorIndex) {
                0 -> colors.secondaryContainer
                1 -> colors.tertiaryContainer
                else -> colors.primaryContainer
              }
              val contentColor = when (colorIndex) {
                0 -> colors.onSecondaryContainer
                1 -> colors.onTertiaryContainer
                else -> colors.onPrimaryContainer
              }
              CompactDossierCard(
                dossier = dossier,
                containerColor = containerColor,
                contentColor = contentColor,
                onClick = { onDossierClick(dossier) },
                modifier = Modifier
                  .weight(1f)
                  .fillMaxHeight(),
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                returningDossierId = returningDossierId,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DossiersMergePillButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  Surface(
    onClick = onClick,
    modifier = modifier.semantics { role = Role.Button },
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
        painter = painterResource(id = R.drawable.ic_files_merge),
        contentDescription = null,
        modifier = Modifier.size(14.dp),
      )
      Text(
        text = "Merge",
        style = typography.labelMediumEmphasized,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun DossiersIndexingCard(
  progress: IndexProgress,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.secondaryContainer,
    contentColor = colors.onSecondaryContainer,
  ) {
    Column(
      modifier = Modifier
        .animateContentSize(motion.defaultSpatialSpec())
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_sparkle),
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "Building your collections",
          style = typography.titleMediumEmphasized,
        )
      }
      Text(
        text = "Related files are being grouped as your phone scans. " +
          "You can check progress on the Now tab.",
        style = typography.bodyMedium,
      )
      when (progress) {
        is IndexProgress.Scanning -> {
          Text(
            text = "Scanning storage (${progress.discoveredCount} found)",
            style = typography.labelLargeEmphasized,
          )
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = colors.onSecondaryContainer,
            trackColor = colors.onSecondaryContainer.copy(alpha = 0.2f),
          )
        }
        is IndexProgress.Indexing -> {
          Text(
            text = "Indexing ${progress.processedCount} of ${progress.totalCount}",
            style = typography.labelLargeEmphasized,
          )
          val animatedFraction by animateFloatAsState(
            targetValue = progress.fraction,
            animationSpec = motion.defaultEffectsSpec(),
            label = "dossiersIndexProgressFraction",
          )
          LinearProgressIndicator(
            progress = { animatedFraction },
            modifier = Modifier.fillMaxWidth(),
            color = colors.onSecondaryContainer,
            trackColor = colors.onSecondaryContainer.copy(alpha = 0.2f),
          )
        }
        else -> Unit
      }
    }
  }
}

@Composable
private fun FeaturedDossierCard(
  dossier: DossierCardUiModel,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  sharedTransitionScope: SharedTransitionScope? = null,
  animatedVisibilityScope: AnimatedVisibilityScope? = null,
  returningDossierId: String? = null,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val countLabel = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"
  val isReturningCard = returningDossierId != null && dossier.id == returningDossierId
  val canShareBounds = sharedTransitionScope != null && animatedVisibilityScope != null
  var isOnScreen by remember { mutableStateOf(isReturningCard) }
  val visibilityModifier = if (canShareBounds) {
    Modifier.onVisibilityChanged(minFractionVisible = 0.001f) { visible ->
      isOnScreen = visible
    }
  } else {
    Modifier
  }
  val attachSharedBounds = isOnScreen || isReturningCard
  val activeSharedScope = if (attachSharedBounds) sharedTransitionScope else null
  val activeVisibilityScope = if (attachSharedBounds) animatedVisibilityScope else null

  Surface(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .then(visibilityModifier)
      .dossierCardSharedBounds(
        dossierId = dossier.id,
        sharedTransitionScope = activeSharedScope,
        animatedVisibilityScope = activeVisibilityScope,
      ),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_dossier),
          contentDescription = null,
          modifier = Modifier.size(22.dp),
        )
        Text(
          text = dossier.name,
          style = typography.titleLargeEmphasized,
          modifier = Modifier
            .weight(1f)
            .dossierTitleSharedBounds(
              dossierId = dossier.id,
              sharedTransitionScope = activeSharedScope,
              animatedVisibilityScope = activeVisibilityScope,
            ),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (dossier.isPinned) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_pin_filled),
            contentDescription = "Pinned",
            modifier = Modifier.size(18.dp),
          )
        }
      }
      dossier.deadline?.let { deadline ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SfmStatusBadge(tone = SfmBadgeTone.Warning) {
            Text(
              text = deadline.badgeLabel,
              style = typography.labelMediumEmphasized,
            )
          }
          Text(
            text = deadline.title,
            style = typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Text(
        text = countLabel,
        style = typography.labelLarge,
      )
      if (dossier.sourceLabels.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          dossier.sourceLabels.take(3).forEach { source ->
            Surface(
              shape = CircleShape,
              border = BorderStroke(1.dp, colors.onPrimaryContainer.copy(alpha = 0.25f)),
              color = colors.surface.copy(alpha = 0.45f),
              contentColor = colors.onPrimaryContainer,
            ) {
              Text(
                text = source,
                style = typography.labelSmallEmphasized,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CompactDossierCard(
  dossier: DossierCardUiModel,
  containerColor: Color,
  contentColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  sharedTransitionScope: SharedTransitionScope? = null,
  animatedVisibilityScope: AnimatedVisibilityScope? = null,
  returningDossierId: String? = null,
) {
  val typography = MaterialTheme.typography
  val countLabel = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"
  val isReturningCard = returningDossierId != null && dossier.id == returningDossierId
  val canShareBounds = sharedTransitionScope != null && animatedVisibilityScope != null
  var isOnScreen by remember { mutableStateOf(isReturningCard) }
  val visibilityModifier = if (canShareBounds) {
    Modifier.onVisibilityChanged(minFractionVisible = 0.001f) { visible ->
      isOnScreen = visible
    }
  } else {
    Modifier
  }
  val attachSharedBounds = isOnScreen || isReturningCard
  val activeSharedScope = if (attachSharedBounds) sharedTransitionScope else null
  val activeVisibilityScope = if (attachSharedBounds) animatedVisibilityScope else null

  Surface(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .then(visibilityModifier)
      .dossierCardSharedBounds(
        dossierId = dossier.id,
        sharedTransitionScope = activeSharedScope,
        animatedVisibilityScope = activeVisibilityScope,
      ),
    shape = MaterialTheme.shapes.extraLarge,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = dossier.name,
          style = typography.titleMediumEmphasized,
          modifier = Modifier
            .weight(1f)
            .dossierTitleSharedBounds(
              dossierId = dossier.id,
              sharedTransitionScope = activeSharedScope,
              animatedVisibilityScope = activeVisibilityScope,
            ),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (dossier.isPinned) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_pin_filled),
            contentDescription = "Pinned",
            modifier = Modifier.size(16.dp),
          )
        }
      }
      Text(text = countLabel, style = typography.bodySmall)
      if (dossier.sourceLabels.isNotEmpty()) {
        Text(
          text = dossier.sourceLabels.take(2).joinToString(" · "),
          style = typography.labelSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
internal fun DossierDetailContent(
  dossier: DossierCardUiModel,
  activeFilter: DossierFilter,
  selectedPaths: Set<String>,
  isSelectionMode: Boolean,
  allVisibleSelected: Boolean,
  nowEpochMillis: Long,
  contentPadding: PaddingValues,
  onBack: () -> Unit,
  onTogglePin: () -> Unit,
  onRenameClick: () -> Unit,
  onDeleteClick: () -> Unit,
  onFilterSelect: (DossierFilter) -> Unit,
  onAddToCalendar: (DossierDeadlineUi) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onFileLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  onAskAboutDossier: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenFile: (FileEntryItem) -> Unit = {},
  onBadgeClick: (FileEntryItem) -> Unit = {},
  canMerge: Boolean = false,
  onMergeClick: () -> Unit = {},
  sharedTransitionScope: SharedTransitionScope? = null,
  animatedVisibilityScope: AnimatedVisibilityScope? = null,
) {
  val availableFilters = remember(dossier.files) { availableDossierFilters(dossier.files) }
  val effectiveFilter = remember(activeFilter, availableFilters) {
    if (activeFilter in availableFilters) activeFilter else DossierFilter.All
  }
  val filteredFiles = remember(dossier.files, effectiveFilter) {
    filterDossierFiles(dossier.files, effectiveFilter)
  }
  val motion = MaterialTheme.motionScheme
  val context = LocalContext.current
  val isPreview = LocalInspectionMode.current
  val density = LocalDensity.current
  val thumbnailSizePx = remember(density) { with(density) { 40.dp.roundToPx() } }
  val fadeSpec = remember(motion) { motion.defaultEffectsSpec<Float>() }
  val placementSpec = remember(motion) { motion.defaultSpatialSpec<IntOffset>() }

  Column(
    modifier = modifier
      .fillMaxSize()
      .padding(top = contentPadding.calculateTopPadding()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    AnimatedContent(
      targetState = isSelectionMode,
      transitionSpec = {
        (
          fadeIn(motion.fastEffectsSpec()) +
            slideInVertically(motion.fastSpatialSpec()) { -it / 4 }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutVertically(motion.fastSpatialSpec()) { -it / 4 }
          ) using SizeTransform(clip = false)
      },
      label = "dossierHeaderSwap",
    ) { selecting ->
      if (selecting) {
        val singleSelected = remember(filteredFiles, selectedPaths) {
          if (selectedPaths.size == 1) filteredFiles.firstOrNull { it.relativePath in selectedPaths } else null
        }
        SelectionTopBar(
          selectedCount = selectedPaths.size,
          allVisibleSelected = allVisibleSelected,
          onClearSelection = onClearSelection,
          onToggleSelectAll = onToggleSelectAll,
          modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
          onMoreClick = singleSelected?.let { item -> { onMoreClick(item) } },
          moreContentDescription = singleSelected?.let { "More actions for ${it.name}" } ?: "More actions",
        )
      } else {
        DossierDetailTopBar(
          isPinned = dossier.isPinned,
          canMerge = canMerge,
          onBack = onBack,
          onTogglePin = onTogglePin,
          onRenameClick = onRenameClick,
          onMergeClick = onMergeClick,
          onDeleteClick = onDeleteClick,
        )
      }
    }

    LazyColumn(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(
        start = 16.dp,
        end = 16.dp,
        bottom = if (isSelectionMode) 96.dp else 16.dp,
      ),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item(key = "dossier_hero", contentType = "dossier_hero") {
        DossierHeroCard(
          dossier = dossier,
          onAddToCalendar = onAddToCalendar,
          modifier = Modifier.animateItem(
            fadeInSpec = fadeSpec,
            placementSpec = placementSpec,
            fadeOutSpec = fadeSpec,
          ),
          sharedTransitionScope = sharedTransitionScope,
          animatedVisibilityScope = animatedVisibilityScope,
        )
      }
      if (availableFilters.size > 1) {
        item(key = "dossier_filters", contentType = "dossier_filters") {
          SfmChipRow(
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
              .fillMaxWidth()
              .animateItem(
                fadeInSpec = fadeSpec,
                placementSpec = placementSpec,
                fadeOutSpec = fadeSpec,
              ),
          ) {
            availableFilters.forEach { filter ->
              key(filter.id) {
                val selected = filter == effectiveFilter
                val count = if (filter == DossierFilter.All) " (${dossier.fileCount})" else ""
                SfmFilterChip(
                  selected = selected,
                  onClick = { onFilterSelect(filter) },
                  showSelectedIcon = false,
                ) {
                  SfmFilterChipDefaults.Label(text = "${filter.label}$count", selected = selected)
                }
              }
            }
          }
        }
      }
      items(
        items = filteredFiles,
        key = { "dos:${it.relativePath}" },
        contentType = { "dossier_file_row" },
      ) { file ->
        FileListRow(
          item = file,
          nowEpochMillis = nowEpochMillis,
          isSelectionMode = isSelectionMode,
          isSelected = file.relativePath in selectedPaths,
          onClick = { onFileClick(file) },
          onOpenClick = { onOpenFile(file) },
          onLongClick = { onFileLongClick(file) },
          onMoreClick = { onMoreClick(file) },
          onBadgeClick = { onBadgeClick(file) },
          showParentPill = true,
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

    CapturedAnimatedVisibility(
      visible = !isSelectionMode,
      enter = fadeIn(motion.defaultEffectsSpec()) +
        slideInVertically(motion.defaultSpatialSpec()) { it } +
        expandVertically(motion.defaultSpatialSpec()),
      exit = fadeOut(motion.fastEffectsSpec()) +
        slideOutVertically(motion.fastSpatialSpec()) { it } +
        shrinkVertically(motion.fastSpatialSpec()),
      label = "dossierAskBar",
    ) {
      SfmCommandBar(
        onClick = onAskAboutDossier,
        modifier = Modifier
          .padding(horizontal = 16.dp)
          .padding(bottom = contentPadding.calculateBottomPadding() + 12.dp),
        leadingContent = { SfmCommandBarDefaults.SparkleIcon() },
      ) {
        SfmCommandBarDefaults.Placeholder(text = "Ask about ${dossier.name}...")
      }
    }
  }
}

@Composable
private fun DossierDetailTopBar(
  isPinned: Boolean,
  canMerge: Boolean,
  onBack: () -> Unit,
  onTogglePin: () -> Unit,
  onRenameClick: () -> Unit,
  onMergeClick: () -> Unit,
  onDeleteClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  var menuExpanded by remember { mutableStateOf(false) }
  val pinTint = if (isPinned) colors.primary else colors.onSurfaceVariant

  SfmTopBar(
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    navigationIcon = {
      SfmTopBarDefaults.BackButton(
        onClick = onBack,
        contentDescription = "Back to collections",
      )
    },
    actions = {
      IconButton(
        onClick = onTogglePin,
        modifier = Modifier.size(44.dp),
      ) {
        AnimatedContent(
          targetState = isPinned,
          transitionSpec = {
            (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.7f)) togetherWith
              (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.7f))
          },
          label = "dossierPinIcon",
        ) { pinned ->
          Icon(
            painter = painterResource(id = if (pinned) R.drawable.ic_files_pin_filled else R.drawable.ic_files_pin),
            contentDescription = if (pinned) "Unpin collection" else "Pin collection",
            tint = pinTint,
            modifier = Modifier.size(22.dp),
          )
        }
      }
      Box {
        SfmTopBarDefaults.ActionButton(
          iconRes = R.drawable.ic_files_more_vert,
          contentDescription = "Collection options",
          onClick = { menuExpanded = true },
        )
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
          DropdownMenuItem(
            text = { Text("Rename collection") },
            leadingIcon = {
              Icon(
                painter = painterResource(id = R.drawable.ic_files_edit),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
            },
            onClick = {
              menuExpanded = false
              onRenameClick()
            },
          )
          if (canMerge) {
            DropdownMenuItem(
              text = { Text("Merge collections") },
              leadingIcon = {
                Icon(
                  painter = painterResource(id = R.drawable.ic_files_merge),
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
              },
              onClick = {
                menuExpanded = false
                onMergeClick()
              },
            )
          }
          DropdownMenuItem(
            text = { Text("Move all files to Trash", color = colors.error) },
            leadingIcon = {
              Icon(
                painter = painterResource(id = R.drawable.ic_files_trash),
                contentDescription = null,
                tint = colors.error,
                modifier = Modifier.size(18.dp),
              )
            },
            onClick = {
              menuExpanded = false
              onDeleteClick()
            },
          )
        }
      }
    },
  )
}

@Composable
private fun DossierHeroCard(
  dossier: DossierCardUiModel,
  onAddToCalendar: (DossierDeadlineUi) -> Unit,
  modifier: Modifier = Modifier,
  sharedTransitionScope: SharedTransitionScope? = null,
  animatedVisibilityScope: AnimatedVisibilityScope? = null,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val fileLabel = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"
  val folderLabel = if (dossier.folderCount == 1) "1 folder" else "${dossier.folderCount} folders"

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .dossierCardSharedBounds(
        dossierId = dossier.id,
        sharedTransitionScope = sharedTransitionScope,
        animatedVisibilityScope = animatedVisibilityScope,
      ),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
  ) {
    Column(
      modifier = Modifier
        .animateContentSize(motion.defaultSpatialSpec())
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(CircleShape)
          .background(colors.surface.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_dossier),
          contentDescription = null,
          modifier = Modifier.size(22.dp),
        )
      }
      Text(
        text = dossier.name,
        style = typography.headlineMediumEmphasized,
        modifier = Modifier.dossierTitleSharedBounds(
          dossierId = dossier.id,
          sharedTransitionScope = sharedTransitionScope,
          animatedVisibilityScope = animatedVisibilityScope,
        ),
      )
      Text(
        text = "$fileLabel from $folderLabel",
        style = typography.bodyMedium,
      )
      dossier.deadline?.let { deadline ->
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = CircleShape,
          border = BorderStroke(1.dp, colors.onPrimaryContainer.copy(alpha = 0.2f)),
          color = colors.surface.copy(alpha = 0.35f),
          contentColor = colors.onPrimaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = deadline.title,
              style = typography.bodySmall,
              modifier = Modifier.weight(1f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Surface(
              onClick = { onAddToCalendar(deadline) },
              shape = CircleShape,
              color = colors.primary,
              contentColor = colors.onPrimary,
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
              ) {
                Icon(
                  painter = painterResource(id = R.drawable.ic_files_calendar_add),
                  contentDescription = null,
                  modifier = Modifier.size(14.dp),
                )
                Text(text = "Add to calendar", style = typography.labelMediumEmphasized, maxLines = 1)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun Modifier.dossierCardSharedBounds(
  dossierId: String,
  sharedTransitionScope: SharedTransitionScope?,
  animatedVisibilityScope: AnimatedVisibilityScope?,
): Modifier {
  if (sharedTransitionScope == null || animatedVisibilityScope == null) return this
  val shape = MaterialTheme.shapes.extraLarge
  val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
  return with(sharedTransitionScope) {
    this@dossierCardSharedBounds.sharedBounds(
      sharedContentState = rememberSharedContentState(key = "dossier-card-$dossierId"),
      animatedVisibilityScope = animatedVisibilityScope,
      boundsTransform = { _, _ -> spatialSpec },
      clipInOverlayDuringTransition = OverlayClip(shape),
    )
  }
}

@Composable
private fun Modifier.dossierTitleSharedBounds(
  dossierId: String,
  sharedTransitionScope: SharedTransitionScope?,
  animatedVisibilityScope: AnimatedVisibilityScope?,
): Modifier {
  if (sharedTransitionScope == null || animatedVisibilityScope == null) return this
  val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
  return with(sharedTransitionScope) {
    this@dossierTitleSharedBounds.sharedBounds(
      sharedContentState = rememberSharedContentState(key = "dossier-title-$dossierId"),
      animatedVisibilityScope = animatedVisibilityScope,
      boundsTransform = { _, _ -> spatialSpec },
      resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.CenterStart),
    )
  }
}

@Composable
internal fun AddToDossierSheetContent(
  item: FileEntryItem,
  dossiers: List<DossierCardUiModel>,
  onAddToExisting: (String) -> Unit,
  onCreateNew: (String) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  var newName by remember(item.relativePath) { mutableStateOf("") }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .imePadding()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(text = "Add to collection", style = typography.headlineSmallEmphasized)
    Text(
      text = item.name,
      style = typography.bodySmall,
      color = colors.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (dossiers.isNotEmpty()) {
      dossiers.forEach { dossier ->
        key(dossier.id) {
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onAddToExisting(dossier.id) },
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
                painter = painterResource(id = R.drawable.ic_files_dossier),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
              )
              Text(text = dossier.name, style = typography.titleSmallEmphasized, modifier = Modifier.weight(1f))
              Text(
                text = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files",
                style = typography.bodySmall,
                color = colors.onSurfaceVariant,
              )
            }
          }
        }
      }
      HorizontalDivider(color = colors.outlineVariant)
    }
    OutlinedTextField(
      value = newName,
      onValueChange = { newName = it },
      singleLine = true,
      label = { Text("New collection name") },
      modifier = Modifier.fillMaxWidth(),
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
      TextButton(onClick = onDismiss) { Text("Cancel") }
      SfmPrimaryButton(
        onClick = { onCreateNew(newName) },
        enabled = newName.trim().isNotEmpty(),
      ) {
        Text("Create")
      }
    }
  }
}

@Composable
internal fun RenameDossierDialog(
  dossier: DossierCardUiModel,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var text by remember(dossier.id) { mutableStateOf(dossier.name) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Rename collection") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        label = { Text("Name") },
      )
    },
    confirmButton = {
      SfmPrimaryButton(onClick = { onConfirm(text) }, enabled = text.trim().isNotEmpty()) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

@Composable
internal fun MergeDossiersSheetContent(
  dossiers: List<DossierCardUiModel>,
  mergeState: MergeDossiersState,
  onToggleDossier: (String) -> Unit,
  onTargetNameChange: (String) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val orderedDossiers = remember(dossiers, mergeState.anchorDossierId) {
    val anchorId = mergeState.anchorDossierId
    if (anchorId == null) {
      dossiers
    } else {
      val anchor = dossiers.firstOrNull { it.id == anchorId }
      if (anchor == null) dossiers else listOf(anchor) + dossiers.filterNot { it.id == anchorId }
    }
  }
  val selectedSet = remember(mergeState.selectedIds) { mergeState.selectedIds.toSet() }
  val selectedDossiers = remember(orderedDossiers, selectedSet) {
    orderedDossiers.filter { it.id in selectedSet }
  }
  val mergedFileCount = remember(selectedDossiers) {
    computeMergedFileCount(selectedDossiers)
  }
  val fileLabel = if (mergedFileCount == 1) "1 file" else "$mergedFileCount files"
  val subtitle = if (selectedDossiers.size < 2) {
    "Select at least 2 collections. Files stay in their folders."
  } else {
    "Combining ${selectedDossiers.size} collections · $fileLabel"
  }
  val canConfirm = selectedDossiers.size >= 2 && mergeState.targetName.trim().isNotEmpty()

  Column(
    modifier = modifier
      .fillMaxWidth()
      .imePadding()
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(text = "Merge collections", style = typography.headlineSmallEmphasized)
      Text(
        text = subtitle,
        style = typography.bodySmall,
        color = colors.onSurfaceVariant,
      )
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .heightIn(max = 260.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(
        items = orderedDossiers,
        key = { it.id },
        contentType = { "merge_dossier_row" },
      ) { dossier ->
        MergeDossierSelectableRow(
          dossier = dossier,
          isSelected = dossier.id in selectedSet,
          onToggle = { onToggleDossier(dossier.id) },
        )
      }
    }

    HorizontalDivider(color = colors.outlineVariant)

    OutlinedTextField(
      value = mergeState.targetName,
      onValueChange = onTargetNameChange,
      singleLine = true,
      label = { Text("Merged collection name") },
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(
        onDone = {
          if (canConfirm) {
            onConfirm()
          }
        },
      ),
      modifier = Modifier.fillMaxWidth(),
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
      TextButton(onClick = onDismiss) { Text("Cancel") }
      SfmPrimaryButton(
        onClick = onConfirm,
        enabled = canConfirm,
      ) {
        Text(
          text = if (selectedDossiers.size >= 2) "Merge (${selectedDossiers.size})" else "Merge",
          style = typography.labelLargeEmphasized,
        )
      }
    }
  }
}

@Composable
private fun MergeDossierSelectableRow(
  dossier: DossierCardUiModel,
  isSelected: Boolean,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val shape = MaterialTheme.shapes.large
  val containerColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.primaryContainer else colors.surfaceContainerHigh,
    animationSpec = motion.fastEffectsSpec(),
  )
  val contentColor = if (isSelected) colors.onPrimaryContainer else colors.onSurface
  val subtitleColor = if (isSelected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant
  val sourceText = remember(dossier.sourceLabels) { dossier.sourceLabels.take(2).joinToString(" · ") }
  val countText = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape),
    shape = shape,
    border = if (isSelected) BorderStroke(1.dp, colors.primary) else null,
    color = Color.Transparent,
    contentColor = contentColor,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .drawBehind { drawRect(color = containerColor.value) }
        .toggleable(
          value = isSelected,
          role = Role.Checkbox,
          onValueChange = { onToggle() },
        )
        .padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      SelectionCheckIndicator(
        isSelected = isSelected,
        contentDescription = null,
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = dossier.name,
          style = typography.titleSmallEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (sourceText.isNotEmpty()) {
          Text(
            text = sourceText,
            style = typography.bodySmall,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (dossier.isPinned) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_pin_filled),
            contentDescription = "Pinned",
            modifier = Modifier.size(16.dp),
          )
        }
        Text(
          text = countText,
          style = typography.bodySmall,
          color = subtitleColor,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
internal fun DeleteDossierConfirmDialog(
  dossier: DossierCardUiModel,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val countLabel = if (dossier.fileCount == 1) "1 file" else "all ${dossier.fileCount} files"
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Move all files to Trash?") },
    text = {
      Text("Move $countLabel in \"${dossier.name}\" to Trash? Files stay in Trash for 30 days.")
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
        Text("Move to Trash")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
