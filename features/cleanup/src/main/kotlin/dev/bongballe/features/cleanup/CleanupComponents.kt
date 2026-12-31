package dev.bongballe.features.cleanup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.design.SfmDuplicateGroupCard
import dev.bongballe.libs.design.SfmDuplicateGroupCardDefaults
import dev.bongballe.libs.design.SfmHeroCard
import dev.bongballe.libs.design.SfmHeroCardDefaults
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
  val border = if (group.isHighlighted) BorderStroke(2.dp, colors.primary) else null

  SfmDuplicateGroupCard(
    modifier = modifier,
    border = border,
    title = { SfmDuplicateGroupCardDefaults.Title(group.title) },
    rationale = { SfmDuplicateGroupCardDefaults.Rationale(group.rationale) },
    headerAction = { SfmDuplicateGroupCardDefaults.IgnoreAction(onClick = onIgnoreGroup) },
    footerNotice = if (group.allSelectedForTrash) {
      { SfmDuplicateGroupCardDefaults.AllCopiesTrashNotice() }
    } else {
      null
    },
  ) {
    group.members.forEach { member ->
      SfmDuplicateGroupCardDefaults.MemberRow(
        displayName = member.displayName,
        metaText = "${formatByteSize(member.sizeBytes)} · ${member.sourceLabel}",
        iconRes = fileIconForType(member.type),
        isSelectedForTrash = member.isSelectedForTrash,
        onToggle = { onToggleMember(member) },
        onOpen = { onOpenMember(member) },
      )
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
