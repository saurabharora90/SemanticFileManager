package dev.bongballe.semanticfilemanager.bugreport

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.design.SfmTopBar
import dev.bongballe.libs.design.SfmTopBarDefaults
import dev.bongballe.semanticfilemanager.R
import java.util.Locale
import dev.bongballe.libs.design.R as DesignR

internal sealed interface BugReportUiState {
  data object Capturing : BugReportUiState

  data class Ready(
    val draft: BugReportDraft,
    val note: String = "",
    val includeScreenshot: Boolean = draft.screenshot != null,
    val includeLogs: Boolean = true,
    val isSaving: Boolean = false,
    val savedResult: ExportResult? = null,
    val errorMessage: String? = null,
  ) : BugReportUiState {
    val hasSelectedAttachment: Boolean
      get() = (includeScreenshot && draft.screenshot != null) || includeLogs
  }
}

@Composable
internal fun BugReportSheetContent(
  state: BugReportUiState,
  onNoteChange: (String) -> Unit,
  onToggleScreenshot: (Boolean) -> Unit,
  onToggleLogs: (Boolean) -> Unit,
  onSaveToDownloads: () -> Unit,
  onShareFiles: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .navigationBarsPadding()
      .imePadding()
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    SfmTopBar(
      navigationIcon = {
        Surface(
          shape = MaterialTheme.shapes.medium,
          color = colors.secondaryContainer,
          contentColor = colors.onSecondaryContainer,
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              painter = painterResource(id = R.drawable.ic_debug_bug_report),
              contentDescription = null,
              modifier = Modifier.size(22.dp),
            )
          }
        }
      },
      title = {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SfmTopBarDefaults.CompactTitle("Report a bug")
          SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
            Text(
              text = "Debug",
              style = typography.labelSmallEmphasized,
            )
          }
        }
      },
      actions = {
        SfmTopBarDefaults.CloseButton(onClick = onDismiss)
      },
    )

    Text(
      text = "Attach these files to share what happened. Nothing is sent over the network.",
      style = typography.bodySmall,
      color = colors.onSurfaceVariant,
    )

    when (state) {
      is BugReportUiState.Capturing -> CapturingSection()
      is BugReportUiState.Ready -> ReadySection(
        state = state,
        onNoteChange = onNoteChange,
        onToggleScreenshot = onToggleScreenshot,
        onToggleLogs = onToggleLogs,
        onSaveToDownloads = onSaveToDownloads,
        onShareFiles = onShareFiles,
      )
    }
  }
}

@Composable
private fun CapturingSection(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 36.dp, horizontal = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      CircularProgressIndicator(modifier = Modifier.size(28.dp))
      Text(
        text = "Capturing screenshot and logs...",
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ReadySection(
  state: BugReportUiState.Ready,
  onNoteChange: (String) -> Unit,
  onToggleScreenshot: (Boolean) -> Unit,
  onToggleLogs: (Boolean) -> Unit,
  onSaveToDownloads: () -> Unit,
  onShareFiles: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val canExport = !state.isSaving && state.hasSelectedAttachment

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    ScreenshotAttachmentCard(
      screenshot = state.draft.screenshot,
      screenshotPreview = state.draft.screenshotPreview,
      checked = state.includeScreenshot && state.draft.screenshot != null,
      enabled = state.draft.screenshot != null && !state.isSaving,
      onCheckedChange = onToggleScreenshot,
    )

    LogsAttachmentCard(
      draft = state.draft,
      note = state.note,
      checked = state.includeLogs,
      enabled = !state.isSaving,
      onCheckedChange = onToggleLogs,
    )

    OutlinedTextField(
      value = state.note,
      onValueChange = onNoteChange,
      label = { Text("What went wrong? (optional)") },
      modifier = Modifier.fillMaxWidth(),
      enabled = !state.isSaving,
      minLines = 2,
      maxLines = 3,
      shape = MaterialTheme.shapes.large,
    )

    state.savedResult?.let { result ->
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
      ) {
        Row(
          modifier = Modifier.padding(14.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_check),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "Saved to ${result.directoryLabel}",
              style = typography.labelLargeEmphasized,
            )
            Text(
              text = result.savedFileNames.joinToString("\n"),
              style = typography.bodySmall,
            )
          }
        }
      }
    }

    state.errorMessage?.let { error ->
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
      ) {
        Text(
          text = error,
          style = typography.bodySmall,
          modifier = Modifier.padding(14.dp),
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      SfmPrimaryButton(
        onClick = onSaveToDownloads,
        enabled = canExport,
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_debug_download),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = if (state.isSaving) "Saving..." else "Save to Downloads",
          style = typography.labelLargeEmphasized,
          maxLines = 1,
          modifier = Modifier.padding(start = 6.dp),
        )
      }

      SfmTonalButton(
        onClick = onShareFiles,
        enabled = canExport,
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_debug_share),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Share",
          style = typography.labelLargeEmphasized,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
private fun ScreenshotAttachmentCard(
  screenshot: CapturedScreenshot?,
  screenshotPreview: ImageBitmap?,
  checked: Boolean,
  enabled: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val decodedBitmap = remember(screenshotPreview, screenshot?.pngBytes) {
    screenshotPreview ?: screenshot?.pngBytes?.let { bytes ->
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
  }

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.surfaceContainerLowest,
    contentColor = colors.onSurface,
    border = BorderStroke(1.dp, colors.outlineVariant),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_debug_screenshot),
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Screenshot",
            style = typography.titleSmallEmphasized,
          )
          val metaText = if (screenshot != null) {
            "${screenshot.widthPx}x${screenshot.heightPx} · ${formatKb(screenshot.pngBytes.size.toLong())}"
          } else {
            "Unavailable for this window"
          }
          Text(
            text = metaText,
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Switch(
          checked = checked,
          onCheckedChange = onCheckedChange,
          enabled = enabled,
        )
      }

      if (decodedBitmap != null) {
        Image(
          bitmap = decodedBitmap,
          contentDescription = "Captured screenshot preview",
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceContainer),
        )
      }
    }
  }
}

@Composable
private fun LogsAttachmentCard(
  draft: BugReportDraft,
  note: String,
  checked: Boolean,
  enabled: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val systemLineCount = (draft.systemLogcat as? SystemLogcatResult.Captured)?.lines?.size ?: 0
  val baseLogBytes = remember(draft) {
    draft.baseLogBytes ?: BugReportCollector.formatBugReportLog(
      metadata = draft.metadata,
      note = "",
      appLogs = draft.appLogLines,
      systemLogcat = draft.systemLogcat,
      performanceSummary = draft.performanceSummary,
    ).toByteArray(Charsets.UTF_8).size.toLong()
  }
  val noteExtraBytes = remember(note) {
    val trimmed = note.trim()
    if (trimmed.isEmpty()) 0L else trimmed.toByteArray(Charsets.UTF_8).size.toLong() + 14L
  }
  val estimatedBytes = baseLogBytes + noteExtraBytes

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.surfaceContainerLowest,
    contentColor = colors.onSurface,
    border = BorderStroke(1.dp, colors.outlineVariant),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_debug_logs),
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Logs & diagnostics",
            style = typography.titleSmallEmphasized,
          )
          val logcatLabel = when (draft.systemLogcat) {
            is SystemLogcatResult.Captured -> "Logcat: $systemLineCount lines"
            is SystemLogcatResult.Unavailable -> "Logcat: unavailable"
          }
          Text(
            text = "In-app: ${draft.appLogLines.size} entries · $logcatLabel · ${formatKb(estimatedBytes)}",
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Switch(
          checked = checked,
          onCheckedChange = onCheckedChange,
          enabled = enabled,
        )
      }

      if (draft.logPreviewLines.isNotEmpty()) {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          color = colors.surfaceContainer,
          contentColor = colors.onSurfaceVariant,
        ) {
          Text(
            text = draft.logPreviewLines.joinToString("\n"),
            style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(10.dp),
          )
        }
      }
    }
  }
}

private fun formatKb(bytes: Long): String {
  val kb = bytes / 1024.0
  return if (kb >= 1024.0) {
    String.format(Locale.US, "%.1f MB", kb / 1024.0)
  } else {
    String.format(Locale.US, "%.1f KB", kb.coerceAtLeast(0.1))
  }
}
