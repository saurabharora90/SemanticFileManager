package dev.bongballe.features.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun DossiersLensContent(
  dossiers: List<DossierCardUiModel>,
  reclaimableBytes: Long,
  bottomContentPadding: PaddingValues,
  onReviewReclaimable: () -> Unit,
  onDossierClick: (DossierCardUiModel) -> Unit,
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
    if (reclaimableBytes > 0L) {
      item(key = "reclaimable_banner") {
        Surface(
          onClick = onReviewReclaimable,
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.extraLarge,
          color = colors.tertiaryContainer,
          contentColor = colors.onTertiaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              painter = painterResource(id = R.drawable.ic_files_sparkle),
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "${formatByteSize(reclaimableBytes)} reclaimable · Review",
              style = typography.titleSmallEmphasized,
              modifier = Modifier.weight(1f),
            )
            Icon(
              painter = painterResource(id = R.drawable.ic_files_chevron_right),
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }
    }

    if (dossiers.isEmpty()) {
      item(key = "empty_dossiers") {
        EmptyStateCard(
          iconRes = R.drawable.ic_files_dossier,
          title = "No dossiers yet",
          subtitle = "Add files to a dossier from the file menu, or run indexing to cluster automatically.",
        )
      }
    } else {
      val featured = dossiers.first()
      item(key = "featured:${featured.id}") {
        FeaturedDossierCard(
          dossier = featured,
          onClick = { onDossierClick(featured) },
        )
      }
      val restRows = dossiers.drop(1).chunked(2)
      items(restRows, key = { pair -> "row:${pair.joinToString { it.id }}" }) { pair ->
        if (pair.size == 1) {
          val dossier = pair.single()
          CompactDossierCard(
            dossier = dossier,
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
            onClick = { onDossierClick(dossier) },
          )
        } else {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            pair.forEachIndexed { index, dossier ->
              val container = when ((index + dossiers.indexOf(dossier)) % 3) {
                0 -> colors.secondaryContainer to colors.onSecondaryContainer
                1 -> colors.tertiaryContainer to colors.onTertiaryContainer
                else -> colors.primaryContainer to colors.onPrimaryContainer
              }
              CompactDossierCard(
                dossier = dossier,
                containerColor = container.first,
                contentColor = container.second,
                onClick = { onDossierClick(dossier) },
                modifier = Modifier
                  .weight(1f)
                  .fillMaxHeight(),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun FeaturedDossierCard(
  dossier: DossierCardUiModel,
  onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val countLabel = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"

  Surface(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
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
          modifier = Modifier.weight(1f),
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
          Surface(
            shape = CircleShape,
            color = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
          ) {
            Text(
              text = deadline.badgeLabel,
              style = typography.labelMediumEmphasized,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
) {
  val typography = MaterialTheme.typography
  val countLabel = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"

  Surface(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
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
          modifier = Modifier.weight(1f),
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
  onFilterSelect: (DossierFilter) -> Unit,
  onAddToCalendar: (DossierDeadlineUi) -> Unit,
  onFileClick: (FileEntryItem) -> Unit,
  onFileLongClick: (FileEntryItem) -> Unit,
  onMoreClick: (FileEntryItem) -> Unit,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  onAskAboutDossier: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val filteredFiles = remember(dossier.files, activeFilter) {
    filterDossierFiles(dossier.files, activeFilter)
  }
  val availableFilters = remember(dossier.files) {
    DossierFilter.entries.filter { filter ->
      filter == DossierFilter.ALL || filterDossierFiles(dossier.files, filter).isNotEmpty()
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .padding(top = contentPadding.calculateTopPadding()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (isSelectionMode) {
      SelectionTopBar(
        selectedCount = selectedPaths.size,
        allVisibleSelected = allVisibleSelected,
        onClearSelection = onClearSelection,
        onToggleSelectAll = onToggleSelectAll,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
      )
    } else {
      DossierDetailTopBar(
        isPinned = dossier.isPinned,
        onBack = onBack,
        onTogglePin = onTogglePin,
        onRenameClick = onRenameClick,
      )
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
      item(key = "dossier_hero") {
        DossierHeroCard(
          dossier = dossier,
          onAddToCalendar = onAddToCalendar,
        )
      }
      item(key = "dossier_filters") {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(availableFilters, key = { it.name }) { filter ->
            val selected = filter == activeFilter
            val count = if (filter == DossierFilter.ALL) " (${dossier.fileCount})" else ""
            Surface(
              onClick = { onFilterSelect(filter) },
              shape = CircleShape,
              color = if (selected) colors.onSurface else colors.surfaceContainerHigh,
              contentColor = if (selected) colors.surface else colors.onSurface,
            ) {
              Text(
                text = "${filter.label}$count",
                style = MaterialTheme.typography.labelLargeEmphasized,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
              )
            }
          }
        }
      }
      items(filteredFiles, key = { "dos:${it.relativePath}" }) { file ->
        FileListRow(
          item = file,
          nowEpochMillis = nowEpochMillis,
          isSelectionMode = isSelectionMode,
          isSelected = file.relativePath in selectedPaths,
          onClick = { onFileClick(file) },
          onLongClick = { onFileLongClick(file) },
          onMoreClick = { onMoreClick(file) },
          showParentPill = true,
        )
      }
    }

    if (!isSelectionMode) {
      Surface(
        onClick = onAskAboutDossier,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
          .padding(bottom = contentPadding.calculateBottomPadding() + 12.dp)
          .height(54.dp),
        shape = CircleShape,
        color = colors.surfaceContainerLowest,
        contentColor = colors.onSurfaceVariant,
        border = BorderStroke(1.dp, colors.outlineVariant),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 18.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_files_sparkle),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Ask about ${dossier.name}...",
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun DossierDetailTopBar(
  isPinned: Boolean,
  onBack: () -> Unit,
  onTogglePin: () -> Unit,
  onRenameClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  var menuExpanded by remember { mutableStateOf(false) }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Surface(
      onClick = onBack,
      modifier = Modifier.size(42.dp),
      shape = CircleShape,
      color = colors.surfaceContainerLow,
      contentColor = colors.onSurface,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_arrow_back),
          contentDescription = "Back to dossiers",
          modifier = Modifier.size(20.dp),
        )
      }
    }
    Spacer(modifier = Modifier.weight(1f))
    IconButton(onClick = onTogglePin) {
      Icon(
        painter = painterResource(id = if (isPinned) R.drawable.ic_files_pin_filled else R.drawable.ic_files_pin),
        contentDescription = if (isPinned) "Unpin dossier" else "Pin dossier",
        tint = if (isPinned) colors.primary else colors.onSurfaceVariant,
      )
    }
    Box {
      IconButton(onClick = { menuExpanded = true }) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_more_vert),
          contentDescription = "Dossier options",
        )
      }
      DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
        DropdownMenuItem(
          text = { Text("Rename dossier") },
          onClick = {
            menuExpanded = false
            onRenameClick()
          },
        )
      }
    }
  }
}

@Composable
private fun DossierHeroCard(
  dossier: DossierCardUiModel,
  onAddToCalendar: (DossierDeadlineUi) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val fileLabel = if (dossier.fileCount == 1) "1 file" else "${dossier.fileCount} files"
  val folderLabel = if (dossier.folderCount == 1) "1 folder" else "${dossier.folderCount} folders"

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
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
      Text(text = dossier.name, style = typography.headlineMediumEmphasized)
      Text(
        text = "$fileLabel across $folderLabel · Zero files moved",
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
  var newName by remember { mutableStateOf("") }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(text = "Add to Dossier", style = typography.headlineSmallEmphasized)
    Text(
      text = item.name,
      style = typography.bodySmall,
      color = colors.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (dossiers.isNotEmpty()) {
      dossiers.forEach { dossier ->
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
      HorizontalDivider(color = colors.outlineVariant)
    }
    OutlinedTextField(
      value = newName,
      onValueChange = { newName = it },
      singleLine = true,
      label = { Text("New dossier name") },
      modifier = Modifier.fillMaxWidth(),
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
      TextButton(onClick = onDismiss) { Text("Cancel") }
      Button(
        onClick = { onCreateNew(newName) },
        enabled = newName.trim().isNotEmpty(),
        shape = CircleShape,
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
    title = { Text("Rename dossier") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        label = { Text("Name") },
      )
    },
    confirmButton = {
      Button(onClick = { onConfirm(text) }, enabled = text.trim().isNotEmpty(), shape = CircleShape) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
