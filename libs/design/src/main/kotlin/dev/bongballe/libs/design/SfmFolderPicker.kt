package dev.bongballe.libs.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Minimal folder entry displayed by [SfmFolderPickerContent]. */
data class SfmFolderPickerItem(val key: String, val name: String)

/**
 * Shared slot-based folder picker body for modal bottom sheets across file operations and folder
 * exclusions.
 */
@Composable
fun SfmFolderPickerContent(
  title: @Composable () -> Unit,
  breadcrumbText: String,
  canNavigateUp: Boolean,
  onNavigateUp: () -> Unit,
  folders: List<SfmFolderPickerItem>,
  onOpenFolder: (SfmFolderPickerItem) -> Unit,
  confirmAction: @Composable () -> Unit,
  dismissAction: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  emptyContent: @Composable () -> Unit = { SfmFolderPickerDefaults.EmptyFolders() },
  folderRowContent: @Composable (SfmFolderPickerItem) -> Unit = { folder ->
    SfmFolderPickerDefaults.FolderRow(
      folder = folder,
      onClick = { onOpenFolder(folder) },
    )
  },
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme

  Column(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(motion.defaultSpatialSpec())
      .padding(horizontal = 20.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AnimatedVisibility(
        visible = canNavigateUp,
        enter = fadeIn(motion.fastEffectsSpec()) +
          expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.Start) +
          scaleIn(motion.fastSpatialSpec(), initialScale = 0.7f),
        exit = fadeOut(motion.fastEffectsSpec()) +
          shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.Start) +
          scaleOut(motion.fastSpatialSpec(), targetScale = 0.7f),
        label = "folderPickerBackButton",
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onNavigateUp, modifier = Modifier.size(36.dp)) {
            Icon(
              painter = painterResource(id = R.drawable.ic_design_arrow_back),
              contentDescription = "Parent folder",
              modifier = Modifier.size(20.dp),
            )
          }
          Spacer(modifier = Modifier.width(8.dp))
        }
      }
      Column(modifier = Modifier.weight(1f)) {
        title()
        Text(
          text = breadcrumbText,
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    HorizontalDivider(color = colors.outlineVariant)

    AnimatedContent(
      targetState = folders,
      contentKey = { it.isEmpty() },
      transitionSpec = {
        fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
      },
      label = "folderPickerContent",
    ) { targetFolders ->
      if (targetFolders.isEmpty()) {
        emptyContent()
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 280.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          items(targetFolders, key = { it.key }, contentType = { "folder_row" }) { folder ->
            Box(
              modifier = Modifier.animateItem(
                fadeInSpec = motion.defaultEffectsSpec(),
                placementSpec = motion.defaultSpatialSpec(),
                fadeOutSpec = motion.defaultEffectsSpec(),
              ),
            ) {
              folderRowContent(folder)
            }
          }
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
      dismissAction()
      confirmAction()
    }
  }
}

/** Default slot composables for [SfmFolderPickerContent]. */
object SfmFolderPickerDefaults {
  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.headlineSmallEmphasized,
      modifier = modifier,
    )
  }

  @Composable
  fun EmptyFolders(
    modifier: Modifier = Modifier,
    text: String = "No subfolders here.",
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = modifier.padding(vertical = 16.dp),
    )
  }

  @Composable
  fun FolderRow(
    folder: SfmFolderPickerItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    val colors = MaterialTheme.colorScheme
    Surface(
      modifier = modifier
        .fillMaxWidth()
        .clickable(onClick = onClick),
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
          painter = painterResource(id = R.drawable.ic_design_folder),
          contentDescription = null,
          tint = colors.tertiary,
          modifier = Modifier.size(24.dp),
        )
        Text(
          text = folder.name,
          style = MaterialTheme.typography.titleSmallEmphasized,
          modifier = Modifier.weight(1f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Icon(
          painter = painterResource(id = R.drawable.ic_design_chevron_right),
          contentDescription = null,
          tint = colors.onSurfaceVariant,
        )
      }
    }
  }

  @Composable
  fun DismissButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    TextButton(onClick = onClick, modifier = modifier) {
      Text(text = text)
    }
  }

  @Composable
  fun ConfirmButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
  ) {
    SfmPrimaryButton(
      onClick = onClick,
      modifier = modifier,
      enabled = enabled,
    ) {
      Text(text = text, style = MaterialTheme.typography.labelLargeEmphasized)
    }
  }
}
