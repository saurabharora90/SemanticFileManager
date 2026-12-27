package dev.bongballe.features.files

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
internal fun SelectionTopBar(
  selectedCount: Int,
  allVisibleSelected: Boolean,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Surface(
      onClick = onClearSelection,
      modifier = Modifier.size(44.dp),
      shape = CircleShape,
      color = colors.surfaceContainerLowest,
      contentColor = colors.onSurface,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_close),
          contentDescription = "Clear selection",
          modifier = Modifier.size(22.dp),
        )
      }
    }
    Text(
      text = "$selectedCount selected",
      style = typography.headlineSmallEmphasized,
      color = colors.onSurface,
      modifier = Modifier.weight(1f),
    )
    Surface(
      onClick = onToggleSelectAll,
      shape = CircleShape,
      color = colors.surfaceContainerLowest,
      contentColor = colors.primary,
    ) {
      Text(
        text = if (allVisibleSelected) "Clear all" else "Select all",
        style = typography.labelLargeEmphasized,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
      )
    }
  }
}

@Composable
internal fun MultiSelectFloatingToolbar(
  hasSelectedFiles: Boolean,
  onShareClick: () -> Unit,
  onMoveClick: () -> Unit,
  onCopyClick: () -> Unit,
  onTrashClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Surface(
      modifier = Modifier
        .weight(1f)
        .height(64.dp),
      shape = CircleShape,
      color = colors.inverseSurface,
      contentColor = colors.inverseOnSurface,
      shadowElevation = 4.dp,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Surface(
          onClick = onShareClick,
          enabled = hasSelectedFiles,
          modifier = Modifier.height(48.dp),
          shape = CircleShape,
          color = if (hasSelectedFiles) colors.primaryContainer else colors.surfaceContainerHighest,
          contentColor = if (hasSelectedFiles) colors.onPrimaryContainer else colors.onSurfaceVariant,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              painter = painterResource(id = R.drawable.ic_files_share),
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Text(text = "Share", style = typography.labelLargeEmphasized, maxLines = 1)
          }
        }
        ToolbarCompactAction(
          iconRes = R.drawable.ic_files_move,
          label = "Move",
          onClick = onMoveClick,
          modifier = Modifier.weight(1f),
        )
        ToolbarCompactAction(
          iconRes = R.drawable.ic_files_copy,
          label = "Copy",
          onClick = onCopyClick,
          modifier = Modifier.weight(1f),
        )
      }
    }

    Surface(
      onClick = onTrashClick,
      enabled = hasSelectedFiles,
      modifier = Modifier.size(60.dp),
      shape = MaterialTheme.shapes.largeIncreased,
      color = if (hasSelectedFiles) colors.errorContainer else colors.surfaceContainerHigh,
      contentColor = if (hasSelectedFiles) colors.onErrorContainer else colors.onSurfaceVariant,
      shadowElevation = 2.dp,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_files_trash),
          contentDescription = "Move selected to Trash",
          modifier = Modifier.size(24.dp),
        )
      }
    }
  }
}

@Composable
private fun ToolbarCompactAction(
  @DrawableRes iconRes: Int,
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(CircleShape)
      .clickable(onClick = onClick)
      .padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Icon(
      painter = painterResource(id = iconRes),
      contentDescription = null,
      modifier = Modifier.size(20.dp),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmallEmphasized,
      maxLines = 1,
    )
  }
}
