package dev.bongballe.features.cleanup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmHeroCard
import dev.bongballe.libs.design.SfmHeroCardDefaults
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.design.R as DesignR

@Composable
internal fun CleanupSummaryHeroCard(
  selectedBytes: Long,
  selectedCount: Int,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val subtitle = when (selectedCount) {
    0 -> "Select files below to move to Trash · Always undoable"
    1 -> "1 file selected · Always undoable"
    else -> "$selectedCount files selected · Always undoable"
  }
  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.tertiaryContainer,
    contentColor = colors.onTertiaryContainer,
    title = { SfmHeroCardDefaults.DisplayMetric(formatByteSize(selectedBytes)) },
    subtitle = { SfmHeroCardDefaults.Subtitle(subtitle) },
  )
}

@Composable
internal fun CleanupDuplicateGroupCard(
  group: CleanupDuplicateGroupUiModel,
  onToggleMember: (CleanupMemberUiModel) -> Unit,
  onOpenMember: (CleanupMemberUiModel) -> Unit,
  onIgnoreGroup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val border = if (group.isHighlighted) BorderStroke(2.dp, colors.primary) else null

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.surfaceContainerLow,
    contentColor = colors.onSurface,
    border = border,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = group.title,
            style = typography.titleMediumEmphasized,
          )
          Text(
            text = group.rationale,
            style = typography.bodyMedium,
            color = colors.onSurfaceVariant,
          )
        }
        TextButton(onClick = onIgnoreGroup) {
          Text(text = "Ignore", style = typography.labelLargeEmphasized)
        }
      }
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        group.members.forEach { member ->
          CleanupDuplicateMemberRow(
            member = member,
            onToggle = { onToggleMember(member) },
            onOpen = { onOpenMember(member) },
          )
        }
      }
    }
  }
}

@Composable
private fun CleanupDuplicateMemberRow(
  member: CleanupMemberUiModel,
  onToggle: () -> Unit,
  onOpen: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val isKept = !member.isSelectedForTrash
  val containerColor = if (isKept) colors.secondaryContainer else colors.surfaceContainerHigh
  val contentColor = if (isKept) colors.onSecondaryContainer else colors.onSurface
  val border = if (isKept) BorderStroke(1.dp, colors.secondary.copy(alpha = 0.55f)) else null

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onToggle),
    shape = RoundedCornerShape(16.dp),
    color = containerColor,
    contentColor = contentColor,
    border = border,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        painter = painterResource(id = fileIconForType(member.type)),
        contentDescription = null,
        tint = if (isKept) colors.secondary else colors.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = member.displayName,
          style = typography.bodyLargeEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "${formatByteSize(member.sizeBytes)} · ${member.sourceLabel}",
          style = typography.bodySmall,
          color = contentColor.copy(alpha = 0.78f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(onClick = onOpen, modifier = Modifier.size(36.dp)) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_open_in_new),
          contentDescription = "Open ${member.displayName}",
          tint = contentColor.copy(alpha = 0.78f),
          modifier = Modifier.size(18.dp),
        )
      }
      if (isKept) {
        Box(
          modifier = Modifier.size(width = 48.dp, height = 36.dp),
          contentAlignment = Alignment.Center,
        ) {
          SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
            Text(text = "Keep", style = typography.labelSmallEmphasized)
          }
        }
      } else {
        Checkbox(
          checked = true,
          onCheckedChange = { onToggle() },
          colors = CheckboxDefaults.colors(
            checkedColor = colors.tertiary,
            checkmarkColor = colors.onTertiary,
          ),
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
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val dateText = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onToggle),
    shape = MaterialTheme.shapes.largeIncreased,
    color = if (item.isSelectedForTrash) colors.tertiaryContainer.copy(alpha = 0.65f) else colors.surfaceContainerLow,
    contentColor = colors.onSurface,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        painter = painterResource(id = fileIconForType(item.type)),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = item.displayName,
          style = typography.bodyLargeEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "${formatByteSize(item.sizeBytes)} · $dateText · ${item.sourceLabel}",
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(onClick = onOpen, modifier = Modifier.size(36.dp)) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_open_in_new),
          contentDescription = "Open ${item.displayName}",
          tint = colors.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
      Checkbox(
        checked = item.isSelectedForTrash,
        onCheckedChange = { onToggle() },
        colors = CheckboxDefaults.colors(
          checkedColor = colors.tertiary,
          checkmarkColor = colors.onTertiary,
        ),
      )
    }
  }
}

private fun fileIconForType(type: DocumentType): Int = when (type) {
  DocumentType.PDF -> DesignR.drawable.ic_design_pdf
  DocumentType.IMAGE -> DesignR.drawable.ic_design_image
  else -> DesignR.drawable.ic_design_file
}
