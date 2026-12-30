package dev.bongballe.features.now

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatRelativeDate
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmHeroCard
import dev.bongballe.libs.design.SfmHeroCardDefaults
import dev.bongballe.libs.design.SfmListItemCard
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.design.R as DesignR

@Composable
internal fun NowDeadlineHeroCard(
  deadline: NowDeadlineCardUiModel,
  onAddToCalendar: () -> Unit,
  onOpenSourceFile: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val border = if (deadline.isHighlighted) BorderStroke(2.dp, colors.primary) else null

  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.secondaryContainer,
    contentColor = colors.onSecondaryContainer,
    border = border,
    eyebrow = {
      SfmHeroCardDefaults.Eyebrow("Upcoming deadline · ${deadline.relativeDuePhrase}")
    },
    title = {
      SfmHeroCardDefaults.Title(deadline.title)
    },
    trailingContent = {
      Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = colors.surface.copy(alpha = 0.72f),
          contentColor = colors.onSecondaryContainer,
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = deadline.monthShort,
              style = typography.labelSmallEmphasized,
            )
            Text(
              text = deadline.dayOfMonth,
              style = typography.titleMediumEmphasized,
            )
          }
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(36.dp),
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_close),
            contentDescription = "Dismiss ${deadline.title}",
            tint = colors.onSecondaryContainer.copy(alpha = 0.78f),
            modifier = Modifier.size(18.dp),
          )
        }
      }
    },
    supportingContent = {
      Surface(
        modifier = Modifier.clickable(onClick = onOpenSourceFile),
        shape = CircleShape,
        color = colors.surface.copy(alpha = 0.6f),
        contentColor = colors.onSecondaryContainer,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            painter = painterResource(id = fileIconForType(deadline.sourceType)),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = deadline.sourceFileName,
            style = typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_open_in_new),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
          )
        }
      }
    },
    actionContent = {
      SfmTonalButton(
        onClick = onAddToCalendar,
        containerColor = colors.secondary,
        contentColor = colors.onSecondary,
      ) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_calendar_add),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Add to calendar",
          style = typography.labelLargeEmphasized,
        )
      }
    },
  )
}

@Composable
internal fun NowStorageSavingsHeroCard(
  savings: NowStorageSavingsUiModel,
  onReviewCleanup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val title = if (savings.reclaimableBytes > 0L) {
    "Free up ${formatByteSize(savings.reclaimableBytes)}"
  } else {
    val noun = if (savings.staleFileCount == 1) "file" else "files"
    "${savings.staleFileCount} large $noun untouched"
  }
  val details = buildList {
    if (savings.duplicateGroupCount > 0) {
      val noun = if (savings.duplicateGroupCount == 1) "group" else "groups"
      add("${savings.duplicateGroupCount} duplicate $noun")
    }
    if (savings.staleFileCount > 0 && savings.reclaimableBytes > 0L) {
      val noun = if (savings.staleFileCount == 1) "file" else "files"
      add("${savings.staleFileCount} large untouched $noun")
    }
    add("Always undoable")
  }.joinToString(" · ")

  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.tertiaryContainer,
    contentColor = colors.onTertiaryContainer,
    eyebrow = { SfmHeroCardDefaults.Eyebrow("Storage cleanup") },
    title = { SfmHeroCardDefaults.Title(title) },
    subtitle = { SfmHeroCardDefaults.Subtitle(details) },
    actionContent = {
      SfmTonalButton(
        onClick = onReviewCleanup,
        containerColor = colors.tertiary,
        contentColor = colors.onTertiary,
      ) {
        Text(
          text = "Review & clean",
          style = typography.labelLargeEmphasized,
        )
      }
    },
  )
}

@Composable
internal fun NowDossiersStrip(
  dossiers: List<NowDossierCardUiModel>,
  hasPinnedDossiers: Boolean,
  onOpenDossier: (String) -> Unit,
  onSeeAllDossiers: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val heading = if (hasPinnedDossiers) "Pinned dossiers" else "Living dossiers"

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    SfmSectionHeader(
      title = { SfmSectionHeaderDefaults.Title(heading) },
      trailingContent = {
        TextButton(onClick = onSeeAllDossiers) {
          Text(text = "See all", style = typography.labelLargeEmphasized)
        }
      },
    )
    LazyRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      contentPadding = PaddingValues(horizontal = 0.dp),
    ) {
      items(dossiers, key = { it.id }) { dossier ->
        Surface(
          modifier = Modifier
            .width(164.dp)
            .clickable { onOpenDossier(dossier.id) },
          shape = MaterialTheme.shapes.extraLarge,
          color = colors.surfaceContainerLow,
          contentColor = colors.onSurface,
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Icon(
                painter = painterResource(id = DesignR.drawable.ic_design_folder),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(22.dp),
              )
              if (dossier.hasActiveAlert) {
                Box(
                  modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.tertiary),
                )
              }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = dossier.name,
                style = typography.titleSmallEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              val fileWord = if (dossier.fileCount == 1) "file" else "files"
              val meta = if (dossier.isPinned) {
                "${dossier.fileCount} $fileWord · Pinned"
              } else {
                "${dossier.fileCount} $fileWord"
              }
              Text(
                text = meta,
                style = typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun NowRecentActivityRow(
  item: NowRecentFileUiModel,
  nowEpochMillis: Long,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val dateText = formatRelativeDate(item.lastModifiedEpochMillis, nowEpochMillis)

  SfmListItemCard(
    modifier = modifier,
    onClick = onClick,
    leadingContent = {
      Icon(
        painter = painterResource(id = fileIconForType(item.type)),
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
    },
    headlineContent = {
      Text(
        text = item.displayName,
        style = typography.bodyLargeEmphasized,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    },
    supportingContent = {
      Text(
        text = "${formatByteSize(item.sizeBytes)} · $dateText",
        style = typography.bodySmall,
        color = colors.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    },
    trailingContent = {
      SfmStatusBadge(tone = SfmBadgeTone.Neutral) {
        Text(
          text = item.sourceLabel,
          style = typography.labelSmallEmphasized,
          maxLines = 1,
        )
      }
    },
  )
}

private fun fileIconForType(type: DocumentType): Int = when (type) {
  DocumentType.PDF -> DesignR.drawable.ic_design_pdf
  DocumentType.IMAGE -> DesignR.drawable.ic_design_image
  else -> DesignR.drawable.ic_design_file
}
