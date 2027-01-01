package dev.bongballe.features.now

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatSearchableInventorySummary
import dev.bongballe.libs.base.isRedundantDeadlineSubtitle
import dev.bongballe.libs.design.SfmChipRow
import dev.bongballe.libs.design.SfmDeadlineCard
import dev.bongballe.libs.design.SfmDeadlineCardDefaults
import dev.bongballe.libs.design.SfmEmptyStateCard
import dev.bongballe.libs.design.SfmHeroCard
import dev.bongballe.libs.design.SfmHeroCardDefaults
import dev.bongballe.libs.design.SfmOutlinedButton
import dev.bongballe.libs.design.SfmSectionHeader
import dev.bongballe.libs.design.SfmSectionHeaderDefaults
import dev.bongballe.libs.design.SfmSuggestionChip
import dev.bongballe.libs.design.SfmSuggestionChipDefaults
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.SearchSuggestionSource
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
  val border = if (deadline.isHighlighted) BorderStroke(2.dp, colors.primary) else null

  SfmDeadlineCard(
    modifier = modifier,
    border = border,
    eyebrow = {
      SfmDeadlineCardDefaults.Eyebrow("Upcoming deadline · ${deadline.relativeDuePhrase}")
    },
    headerAction = {
      SfmDeadlineCardDefaults.IgnoreAction(onClick = onDismiss)
    },
    title = {
      SfmDeadlineCardDefaults.Title(deadline.title)
    },
    subtitle = deadline.contextSnippet
      .takeIf { it.isNotBlank() && !isRedundantDeadlineSubtitle(deadline.title, it) }
      ?.let { snippet -> { SfmDeadlineCardDefaults.Subtitle(snippet) } },
    dateBadge = {
      SfmDeadlineCardDefaults.DateBadge(
        monthShort = deadline.monthShort,
        dayOfMonth = deadline.dayOfMonth,
      )
    },
    supportingContent = {
      SfmDeadlineCardDefaults.SourceFilePill(
        fileName = deadline.sourceFileName,
        iconRes = fileIconForType(deadline.sourceType),
        onClick = onOpenSourceFile,
      )
    },
    actionContent = {
      SfmDeadlineCardDefaults.AddToCalendarButton(onClick = onAddToCalendar)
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
  }.joinToString(" · ")

  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.tertiaryContainer,
    contentColor = colors.onTertiaryContainer,
    eyebrow = { SfmHeroCardDefaults.Eyebrow("Storage cleanup") },
    title = { SfmHeroCardDefaults.Title(title) },
    subtitle = details.takeIf { it.isNotEmpty() }?.let { { SfmHeroCardDefaults.Subtitle(it) } },
    supportingContent = savings.topDuplicateFileName?.let { fileName ->
      {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(14.dp),
          color = colors.surface.copy(alpha = 0.6f),
          contentColor = colors.onTertiaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              painter = painterResource(id = fileIconForType(savings.topDuplicateType ?: DocumentType.OTHER)),
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
              Text(
                text = fileName,
                style = typography.labelLargeEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              savings.topDuplicateLocations?.let { locations ->
                Text(
                  text = locations,
                  style = typography.bodySmall,
                  color = colors.onTertiaryContainer.copy(alpha = 0.82f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    },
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
  val heading = if (hasPinnedDossiers) "Pinned collections" else "Collections"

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
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      dossiers.forEach { dossier ->
        key(dossier.id) {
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
}

@Composable
internal fun NowReadyToSearchCard(
  nudge: NowSearchNudgeUiModel,
  onOpenSearch: (String?) -> Unit,
  onDismiss: () -> Unit,
  onScanPhotosNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (nudge.isCompact) {
    NowReadyToSearchCompactCard(
      nudge = nudge,
      onOpenSearch = onOpenSearch,
      onDismiss = onDismiss,
      onScanPhotosNow = onScanPhotosNow,
      modifier = modifier,
    )
  } else {
    NowReadyToSearchHeroCard(
      nudge = nudge,
      onOpenSearch = onOpenSearch,
      onDismiss = onDismiss,
      onScanPhotosNow = onScanPhotosNow,
      modifier = modifier,
    )
  }
}

@Composable
private fun NowReadyToSearchHeroCard(
  nudge: NowSearchNudgeUiModel,
  onOpenSearch: (String?) -> Unit,
  onDismiss: () -> Unit,
  onScanPhotosNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val fileWord = if (nudge.totalSearchableCount == 1) "file" else "files"
  val hasDeferred = nudge.deferredCameraCount > 0 || nudge.pendingOcrModelCount > 0

  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
    eyebrow = { SfmHeroCardDefaults.Eyebrow("Ready · On-device") },
    trailingContent = {
      IconButton(onClick = onDismiss) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_close),
          contentDescription = "Dismiss",
          tint = colors.onPrimaryContainer,
          modifier = Modifier.size(18.dp),
        )
      }
    },
    title = {
      SfmHeroCardDefaults.Title("Search inside ${nudge.totalSearchableCount} $fileWord")
    },
    subtitle = {
      SfmHeroCardDefaults.Subtitle(formatSearchableInventorySubtitle(nudge))
    },
    supportingContent = if (nudge.suggestions.isNotEmpty()) {
      {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Try from your files:",
            style = typography.labelMediumEmphasized,
            color = colors.onPrimaryContainer.copy(alpha = 0.85f),
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            nudge.suggestions.forEach { suggestion ->
              SfmSuggestionChip(
                label = suggestion.query,
                onClick = { onOpenSearch(suggestion.query) },
                badge = if (suggestion.source == SearchSuggestionSource.OCR_IMAGE) {
                  { SfmSuggestionChipDefaults.OcrBadge() }
                } else {
                  null
                },
              )
            }
          }
        }
      }
    } else {
      null
    },
    actionContent = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SfmTonalButton(
          onClick = { onOpenSearch(null) },
          containerColor = colors.primary,
          contentColor = colors.onPrimary,
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_search),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Search your files",
            style = typography.labelLargeEmphasized,
          )
        }
        if (hasDeferred) {
          DeferredScanFooter(
            nudge = nudge,
            onScanPhotosNow = onScanPhotosNow,
          )
        }
      }
    },
  )
}

@Composable
private fun NowReadyToSearchCompactCard(
  nudge: NowSearchNudgeUiModel,
  onOpenSearch: (String?) -> Unit,
  onDismiss: () -> Unit,
  onScanPhotosNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val fileWord = if (nudge.totalSearchableCount == 1) "file" else "files"
  val hasDeferred = nudge.deferredCameraCount > 0 || nudge.pendingOcrModelCount > 0

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.22f)),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 4.dp, bottom = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_sparkle),
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Search inside ${nudge.totalSearchableCount} $fileWord",
          style = typography.titleSmallEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_close),
            contentDescription = "Dismiss",
            tint = colors.onPrimaryContainer,
            modifier = Modifier.size(16.dp),
          )
        }
      }
      if (nudge.suggestions.isNotEmpty()) {
        SfmChipRow(
          modifier = Modifier.fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          nudge.suggestions.forEach { suggestion ->
            key("${suggestion.source}:${suggestion.query}") {
              SfmSuggestionChip(
                label = suggestion.query,
                onClick = { onOpenSearch(suggestion.query) },
                badge = if (suggestion.source == SearchSuggestionSource.OCR_IMAGE) {
                  { SfmSuggestionChipDefaults.OcrBadge() }
                } else {
                  null
                },
              )
            }
          }
        }
      } else {
        SfmTonalButton(
          onClick = { onOpenSearch(null) },
          modifier = Modifier.padding(horizontal = 16.dp),
          containerColor = colors.primary,
          contentColor = colors.onPrimary,
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_search),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "Search your files",
            style = typography.labelLargeEmphasized,
          )
        }
      }
      if (hasDeferred) {
        DeferredScanFooter(
          nudge = nudge,
          onScanPhotosNow = onScanPhotosNow,
          modifier = Modifier.padding(horizontal = 16.dp),
        )
      }
    }
  }
}

@Composable
private fun DeferredScanFooter(
  nudge: NowSearchNudgeUiModel,
  onScanPhotosNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    HorizontalDivider(color = colors.onPrimaryContainer.copy(alpha = 0.16f))
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = formatDeferredFooterLabel(nudge),
        style = typography.bodySmall,
        color = colors.onPrimaryContainer.copy(alpha = 0.85f),
        modifier = Modifier.weight(1f),
      )
      if (nudge.deferredCameraCount > 0) {
        TextButton(onClick = onScanPhotosNow) {
          Text(
            text = "Scan now",
            style = typography.labelLargeEmphasized,
            color = colors.onPrimaryContainer,
          )
        }
      }
    }
  }
}

@Composable
internal fun NowIndexingEmptyStateCard(
  notificationsEnabled: Boolean,
  onEnableNotifications: () -> Unit,
  onExploreFiles: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val subtitleText = if (notificationsEnabled) {
    "We're reading your PDFs, docs, and screenshots on-device so you can search inside them. " +
      "Deadlines, cleanup suggestions, and collections will appear here once ready. We'll notify you when it's done."
  } else {
    "We're reading your PDFs, docs, and screenshots on-device so you can search inside them. " +
      "Enable notifications to know when it's ready, or check back later."
  }

  SfmEmptyStateCard(
    modifier = modifier,
    icon = {
      Icon(
        painter = painterResource(id = DesignR.drawable.ic_design_sparkle),
        contentDescription = null,
        tint = colors.primary,
        modifier = Modifier.size(32.dp),
      )
    },
    title = {
      Text(
        text = "Getting your files ready",
        style = typography.titleMediumEmphasized,
        textAlign = TextAlign.Center,
      )
    },
    subtitle = {
      Text(
        text = subtitleText,
        style = typography.bodyMedium,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    },
    action = {
      if (notificationsEnabled) {
        SfmTonalButton(
          onClick = onExploreFiles,
          modifier = Modifier.padding(top = 6.dp),
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_folder),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Explore files",
            style = typography.labelLargeEmphasized,
          )
        }
      } else {
        FlowRow(
          modifier = Modifier.padding(top = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SfmTonalButton(onClick = onEnableNotifications) {
            Text(
              text = "Enable notifications",
              style = typography.labelLargeEmphasized,
            )
          }
          SfmOutlinedButton(onClick = onExploreFiles) {
            Icon(
              painter = painterResource(id = DesignR.drawable.ic_design_folder),
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Explore files",
              style = typography.labelLargeEmphasized,
            )
          }
        }
      }
    },
  )
}

private fun formatSearchableInventorySubtitle(nudge: NowSearchNudgeUiModel): String {
  val summary = formatSearchableInventorySummary(
    searchableDocumentCount = nudge.searchableDocumentCount,
    searchableImageCount = nudge.searchableImageCount,
  )
  val verb = if (nudge.totalSearchableCount == 1) "is" else "are"
  return "$summary $verb now searchable by what's inside."
}

private fun formatDeferredFooterLabel(nudge: NowSearchNudgeUiModel): String = buildList {
  if (nudge.deferredCameraCount > 0) {
    val noun = if (nudge.deferredCameraCount == 1) "photo" else "photos"
    add("${nudge.deferredCameraCount} camera $noun queued")
  }
  if (nudge.pendingOcrModelCount > 0) {
    val noun = if (nudge.pendingOcrModelCount == 1) "file" else "files"
    add("${nudge.pendingOcrModelCount} $noun waiting for OCR model")
  }
}.joinToString(" · ")

private fun fileIconForType(type: DocumentType): Int = when (type) {
  DocumentType.PDF -> DesignR.drawable.ic_design_pdf
  DocumentType.IMAGE -> DesignR.drawable.ic_design_image
  else -> DesignR.drawable.ic_design_file
}
