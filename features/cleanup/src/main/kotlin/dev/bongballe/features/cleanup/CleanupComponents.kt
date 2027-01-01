package dev.bongballe.features.cleanup

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.design.SfmDuplicateGroupCard
import dev.bongballe.libs.design.SfmDuplicateGroupCardDefaults
import dev.bongballe.libs.design.SfmFileRowDefaults
import dev.bongballe.libs.design.SfmFileThumbnail
import dev.bongballe.libs.design.SfmHeroCard
import dev.bongballe.libs.design.SfmHeroCardDefaults
import dev.bongballe.libs.design.SfmListItemCard
import dev.bongballe.libs.design.SfmTonalButton

@Composable
internal fun CleanupSummaryHeroCard(
  reclaimableBytes: Long,
  duplicateGroupCount: Int,
  largeFileCount: Int,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val dupLabel = if (duplicateGroupCount == 1) "1 duplicate group" else "$duplicateGroupCount duplicate groups"
  val largeLabel = if (largeFileCount == 1) "1 large untouched file" else "$largeFileCount large untouched files"
  val subtitle = when {
    duplicateGroupCount > 0 && largeFileCount > 0 -> "$dupLabel · $largeLabel"
    duplicateGroupCount > 0 -> dupLabel
    largeFileCount > 0 -> largeLabel
    else -> "Review items below"
  }
  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.tertiaryContainer,
    contentColor = colors.onTertiaryContainer,
    title = {
      AnimatedContent(
        targetState = formatByteSize(reclaimableBytes),
        transitionSpec = {
          fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
        },
        label = "cleanupHeroBytes",
      ) { metric ->
        SfmHeroCardDefaults.DisplayMetric(metric)
      }
    },
    subtitle = { SfmHeroCardDefaults.Subtitle(subtitle) },
  )
}

@Composable
internal fun BulkDuplicateSelectionBar(
  selectedCount: Int,
  allDefaultSelected: Boolean,
  hasAllCopiesWarning: Boolean,
  onToggleSelectAll: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val statusText = when {
    selectedCount == 0 -> "None selected"
    hasAllCopiesWarning && selectedCount == 1 -> "1 copy selected"
    hasAllCopiesWarning -> "$selectedCount copies selected"
    selectedCount == 1 -> "1 copy selected · 1 kept per group"
    else -> "$selectedCount copies selected · 1 kept per group"
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = statusText,
      style = typography.labelMediumEmphasized,
      color = colors.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    SfmTonalButton(
      onClick = onToggleSelectAll,
      containerColor = colors.surfaceContainerHigh,
      contentColor = colors.primary,
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) {
      Text(
        text = if (allDefaultSelected) "Clear all" else "Select all",
        style = typography.labelLargeEmphasized,
      )
    }
  }
}

@Composable
internal fun CleanupDuplicateGroupCard(
  group: CleanupDuplicateGroupUiModel,
  onToggleMember: (CleanupMemberUiModel) -> Unit,
  onOpenMember: (CleanupMemberUiModel) -> Unit,
  onIgnoreGroup: () -> Unit,
  onTrashGroup: () -> Unit,
  modifier: Modifier = Modifier,
  context: Context = LocalContext.current,
  isPreview: Boolean = LocalInspectionMode.current,
  thumbnailSizePx: Int? = null,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val border = if (group.isHighlighted) BorderStroke(2.dp, colors.primary) else null

  SfmDuplicateGroupCard(
    modifier = modifier,
    border = border,
    title = { SfmDuplicateGroupCardDefaults.Title(group.title) },
    rationale = { SfmDuplicateGroupCardDefaults.Rationale(group.rationale) },
    headerAction = {
      SfmDuplicateGroupCardDefaults.IgnoreAction(
        onClick = onIgnoreGroup,
        enabled = !group.isBusy,
      )
    },
    footerNotice = if (group.allSelectedForTrash) {
      { SfmDuplicateGroupCardDefaults.AllCopiesTrashNotice() }
    } else {
      null
    },
    actionContent = {
      SfmTonalButton(
        onClick = onTrashGroup,
        enabled = group.selectedCount > 0 && !group.isBusy,
        containerColor = colors.tertiary,
        contentColor = colors.onTertiary,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(text = group.ctaLabel, style = typography.labelLargeEmphasized)
      }
    },
  ) {
    group.members.forEach { member ->
      key(member.documentId.relativePath) {
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = member.displayName,
          metaText = member.metaText,
          isSelectedForTrash = member.isSelectedForTrash,
          onToggle = { onToggleMember(member) },
          enabled = !group.isBusy,
          leadingContent = {
            SfmFileThumbnail(
              file = member.file,
              displayName = member.displayName,
              documentType = member.type,
              lastModifiedEpochMillis = member.lastModifiedEpochMillis,
              sizeBytes = member.sizeBytes,
              isPreview = isPreview,
              context = context,
              targetSizePx = thumbnailSizePx,
              onClick = if (!group.isBusy) {
                { onOpenMember(member) }
              } else {
                null
              },
              modifier = Modifier.size(40.dp),
            )
          },
        )
      }
    }
  }
}

@Composable
internal fun CleanupLargeFileRow(
  item: CleanupLargeFileUiModel,
  nowEpochMillis: Long,
  onToggle: () -> Unit,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  shape: Shape = MaterialTheme.shapes.largeIncreased,
  context: Context = LocalContext.current,
  isPreview: Boolean = LocalInspectionMode.current,
  thumbnailSizePx: Int? = null,
) {
  val colors = MaterialTheme.colorScheme
  val subtitleText = item.subtitleText
    ?: "${formatByteSize(item.sizeBytes)} · ${formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)} · " +
    item.sourceLabel

  SfmListItemCard(
    modifier = modifier,
    onClick = if (enabled) onToggle else null,
    shape = shape,
    containerColor = if (item.isSelectedForTrash) {
      colors.tertiaryContainer.copy(alpha = 0.65f)
    } else {
      colors.surfaceContainerLow
    },
    contentColor = colors.onSurface,
    contentPadding = PaddingValues(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
    minHeight = 60.dp,
    leadingContent = {
      SfmFileThumbnail(
        file = item.file,
        displayName = item.displayName,
        documentType = item.type,
        lastModifiedEpochMillis = item.lastModifiedEpochMillis,
        sizeBytes = item.sizeBytes,
        isPreview = isPreview,
        context = context,
        targetSizePx = thumbnailSizePx,
        onClick = if (enabled) onOpen else null,
        modifier = Modifier.size(40.dp),
      )
    },
    headlineContent = {
      SfmFileRowDefaults.Title(text = item.displayName)
    },
    supportingContent = {
      SfmFileRowDefaults.Subtitle(
        text = subtitleText,
        color = colors.onSurfaceVariant,
      )
    },
    trailingContent = {
      Checkbox(
        checked = item.isSelectedForTrash,
        enabled = enabled,
        onCheckedChange = { onToggle() },
        colors = CheckboxDefaults.colors(
          checkedColor = colors.tertiary,
          checkmarkColor = colors.onTertiary,
        ),
      )
    },
  )
}
