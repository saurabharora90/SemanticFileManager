package dev.bongballe.features.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.base.isRedundantDeadlineSubtitle
import dev.bongballe.libs.design.SfmDeadlineCard
import dev.bongballe.libs.design.SfmDeadlineCardDefaults
import dev.bongballe.libs.design.SfmDuplicateGroupCard
import dev.bongballe.libs.design.SfmDuplicateGroupCardDefaults
import dev.bongballe.libs.design.SfmFileThumbnail
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.design.R as DesignR

@Composable
internal fun FileDeadlineInsightSheetContent(
  sheet: ActiveFileInsightSheet.Deadline,
  onOpenFile: () -> Unit,
  onAddToCalendar: () -> Unit,
  onIgnore: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 16.dp)
      .padding(bottom = 24.dp),
  ) {
    SfmDeadlineCard(
      eyebrow = {
        SfmDeadlineCardDefaults.Eyebrow("Upcoming deadline · ${sheet.relativeDuePhrase}")
      },
      headerAction = {
        SfmDeadlineCardDefaults.IgnoreAction(onClick = onIgnore)
      },
      title = {
        SfmDeadlineCardDefaults.Title(sheet.title)
      },
      subtitle = if (sheet.contextSnippet.isNotBlank() &&
        !isRedundantDeadlineSubtitle(sheet.title, sheet.contextSnippet)
      ) {
        { SfmDeadlineCardDefaults.Subtitle(sheet.contextSnippet) }
      } else {
        null
      },
      dateBadge = {
        SfmDeadlineCardDefaults.DateBadge(
          monthShort = sheet.monthShort,
          dayOfMonth = sheet.dayOfMonth,
        )
      },
      supportingContent = {
        SfmDeadlineCardDefaults.SourceFilePill(
          fileName = sheet.sourceFileName,
          iconRes = insightFileIcon(sheet.sourceType),
          onClick = onOpenFile,
        )
      },
      actionContent = {
        SfmDeadlineCardDefaults.AddToCalendarButton(
          onClick = onAddToCalendar,
          modifier = Modifier.fillMaxWidth(),
        )
      },
    )
  }
}

@Composable
internal fun FileDuplicateInsightSheetContent(
  sheet: ActiveFileInsightSheet.Duplicate,
  onToggleMember: (DocumentId) -> Unit,
  onOpenMember: (DocumentId) -> Unit,
  onIgnore: () -> Unit,
  onMoveSelectedToTrash: () -> Unit,
  onOpenReviewAndClean: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val ctaLabel = when {
    sheet.selectedCount == 0 -> "Select copies to move to Trash"
    sheet.allSelectedForTrash ->
      "Move all ${sheet.selectedCount} copies to Trash (${formatByteSize(sheet.selectedBytes)})"
    sheet.selectedCount == 1 -> "Move 1 copy to Trash (${formatByteSize(sheet.selectedBytes)})"
    else -> "Move ${sheet.selectedCount} copies to Trash (${formatByteSize(sheet.selectedBytes)})"
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 16.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    SfmDuplicateGroupCard(
      containerColor = colors.surfaceContainerLowest,
      title = { SfmDuplicateGroupCardDefaults.Title(sheet.title) },
      rationale = { SfmDuplicateGroupCardDefaults.Rationale(sheet.rationale) },
      headerAction = { SfmDuplicateGroupCardDefaults.IgnoreAction(onClick = onIgnore) },
      footerNotice = if (sheet.allSelectedForTrash) {
        { SfmDuplicateGroupCardDefaults.AllCopiesTrashNotice() }
      } else {
        null
      },
      actionContent = {
        SfmTonalButton(
          onClick = onMoveSelectedToTrash,
          enabled = sheet.selectedCount > 0,
          containerColor = colors.tertiary,
          contentColor = colors.onTertiary,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(text = ctaLabel, style = typography.labelLargeEmphasized)
        }
      },
    ) {
      sheet.members.forEach { member ->
        SfmDuplicateGroupCardDefaults.MemberRow(
          displayName = member.displayName,
          metaText = "${formatByteSize(member.sizeBytes)} · ${member.sourceLabel}",
          isSelectedForTrash = member.isSelectedForTrash,
          onToggle = { onToggleMember(member.documentId) },
          leadingContent = {
            SfmFileThumbnail(
              file = member.file,
              displayName = member.displayName,
              documentType = member.type,
              lastModifiedEpochMillis = member.lastModifiedEpochMillis,
              sizeBytes = member.sizeBytes,
              onClick = { onOpenMember(member.documentId) },
              modifier = Modifier.size(40.dp),
            )
          },
        )
      }
    }
    TextButton(
      onClick = onOpenReviewAndClean,
      modifier = Modifier.align(Alignment.CenterHorizontally),
    ) {
      Text(text = "Open Review & clean", style = typography.labelLargeEmphasized)
    }
  }
}

private fun insightFileIcon(type: DocumentType): Int = when (type) {
  DocumentType.PDF -> DesignR.drawable.ic_design_pdf
  DocumentType.IMAGE -> DesignR.drawable.ic_design_image
  else -> DesignR.drawable.ic_design_file
}
