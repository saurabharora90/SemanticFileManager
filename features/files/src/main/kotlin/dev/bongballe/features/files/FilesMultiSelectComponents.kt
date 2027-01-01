package dev.bongballe.features.files

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults

@Composable
internal fun SelectionTopBar(
  selectedCount: Int,
  allVisibleSelected: Boolean,
  onClearSelection: () -> Unit,
  onToggleSelectAll: () -> Unit,
  modifier: Modifier = Modifier,
  onMoreClick: (() -> Unit)? = null,
  moreContentDescription: String = "More actions",
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme

  SfmTopBar(
    modifier = modifier,
    navigationIcon = {
      SfmTopBarDefaults.CloseButton(
        onClick = onClearSelection,
        contentDescription = "Clear selection",
      )
    },
    title = {
      AnimatedContent(
        targetState = selectedCount,
        transitionSpec = {
          val direction = if (targetState >= initialState) 1 else -1
          (
            fadeIn(motion.fastEffectsSpec()) +
              slideInVertically(motion.fastSpatialSpec()) { height -> direction * height / 2 }
            ) togetherWith (
            fadeOut(motion.fastEffectsSpec()) +
              slideOutVertically(motion.fastSpatialSpec()) { height -> -direction * height / 2 }
            ) using SizeTransform(clip = false)
        },
        label = "selectedCount",
      ) { count ->
        SfmTopBarDefaults.CompactTitle(text = "$count selected")
      }
    },
    actions = {
      SfmTonalButton(
        onClick = onToggleSelectAll,
        containerColor = colors.surfaceContainerLowest,
        contentColor = colors.primary,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        modifier = Modifier
          .height(44.dp)
          .animateContentSize(motion.fastSpatialSpec()),
      ) {
        Text(
          text = if (allVisibleSelected) "Clear all" else "Select all",
          style = typography.labelLargeEmphasized,
        )
      }
      CapturedAnimatedVisibility(
        visible = onMoreClick != null,
        enter = fadeIn(motion.fastEffectsSpec()) +
          expandHorizontally(motion.fastSpatialSpec()) +
          scaleIn(motion.fastSpatialSpec(), initialScale = 0.7f),
        exit = fadeOut(motion.fastEffectsSpec()) +
          shrinkHorizontally(motion.fastSpatialSpec()) +
          scaleOut(motion.fastSpatialSpec(), targetScale = 0.7f),
        label = "selectionMoreAction",
      ) {
        Surface(
          onClick = { onMoreClick?.invoke() },
          modifier = Modifier.size(44.dp),
          shape = CircleShape,
          color = colors.surfaceContainerLowest,
          contentColor = colors.onSurface,
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              painter = painterResource(id = R.drawable.ic_files_more_vert),
              contentDescription = moreContentDescription,
              modifier = Modifier.size(22.dp),
            )
          }
        }
      }
    },
  )
}

@Composable
internal fun MultiSelectFloatingToolbar(
  hasSelectedFiles: Boolean,
  canTrashSelected: Boolean,
  onShareClick: () -> Unit,
  onMoveClick: () -> Unit,
  onCopyClick: () -> Unit,
  onTrashClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val shareContainerColor by animateColorAsState(
    targetValue = if (hasSelectedFiles) colors.primaryContainer else colors.surfaceContainerHighest,
    animationSpec = motion.fastEffectsSpec(),
    label = "shareContainerColor",
  )
  val shareContentColor by animateColorAsState(
    targetValue = if (hasSelectedFiles) colors.onPrimaryContainer else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "shareContentColor",
  )
  val trashContainerColor by animateColorAsState(
    targetValue = if (canTrashSelected) colors.errorContainer else colors.surfaceContainerHigh,
    animationSpec = motion.fastEffectsSpec(),
    label = "trashContainerColor",
  )
  val trashContentColor by animateColorAsState(
    targetValue = if (canTrashSelected) colors.onErrorContainer else colors.onSurfaceVariant,
    animationSpec = motion.fastEffectsSpec(),
    label = "trashContentColor",
  )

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
          color = shareContainerColor,
          contentColor = shareContentColor,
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
      enabled = canTrashSelected,
      modifier = Modifier.size(60.dp),
      shape = MaterialTheme.shapes.largeIncreased,
      color = trashContainerColor,
      contentColor = trashContentColor,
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
