package dev.bongballe.features.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.base.formatByteSize
import dev.bongballe.libs.base.formatSearchableInventorySummary
import dev.bongballe.libs.design.SfmBadgeTone
import dev.bongballe.libs.design.SfmFileRowDefaults
import dev.bongballe.libs.design.SfmFileThumbnail
import dev.bongballe.libs.design.SfmHeroCard
import dev.bongballe.libs.design.SfmHeroCardDefaults
import dev.bongballe.libs.design.SfmListItemCard
import dev.bongballe.libs.design.SfmStatusBadge
import dev.bongballe.libs.design.SfmSuggestionChip
import dev.bongballe.libs.design.SfmSuggestionChipDefaults
import dev.bongballe.libs.design.SfmTonalButton
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestionSource
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import dev.bongballe.libs.design.R as DesignR

@Composable
internal fun SearchInputHeader(
  query: String,
  queryRevision: Long,
  scopedDossierName: String?,
  onQueryChange: (String) -> Unit,
  onSubmitQuery: () -> Unit,
  onClearQuery: () -> Unit,
  onClearScope: () -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier,
  focusRequestKey: Long? = null,
  focusRequester: FocusRequester = remember { FocusRequester() },
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val keyboardController = LocalSoftwareKeyboardController.current
  val textFieldState = rememberTextFieldState(initialText = query)
  val latestQuery by rememberUpdatedState(query)
  val latestOnQueryChange by rememberUpdatedState(onQueryChange)

  LaunchedEffect(queryRevision) {
    if (textFieldState.text.toString() != latestQuery) {
      textFieldState.setTextAndPlaceCursorAtEnd(latestQuery)
    }
  }
  LaunchedEffect(textFieldState) {
    snapshotFlow { textFieldState.text.toString() }
      .distinctUntilChanged()
      .drop(1)
      .collect { value ->
        if (value != latestQuery) {
          latestOnQueryChange(value)
        }
      }
  }
  if (focusRequestKey != null) {
    LaunchedEffect(focusRequestKey) {
      withFrameNanos { }
      focusRequester.requestFocus()
      keyboardController?.show()
    }
  }

  val placeholder = if (scopedDossierName != null) {
    "Ask about $scopedDossierName..."
  } else {
    "Search inside files or ask..."
  }

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Surface(
        modifier = Modifier.weight(1f),
        shape = CircleShape,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.5.dp, colors.primary),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(start = 14.dp, end = if (textFieldState.text.isNotEmpty()) 2.dp else 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_search),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(20.dp),
          )
          BasicTextField(
            state = textFieldState,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmitQuery() },
            modifier = Modifier
              .weight(1f)
              .focusRequester(focusRequester),
            decorator = { innerTextField ->
              if (textFieldState.text.isEmpty()) {
                Text(
                  text = placeholder,
                  style = typography.bodyMedium,
                  color = colors.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              innerTextField()
            },
          )
          if (textFieldState.text.isNotEmpty()) {
            IconButton(onClick = onClearQuery) {
              Icon(
                painter = painterResource(id = DesignR.drawable.ic_design_close),
                contentDescription = "Clear search",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }
      TextButton(onClick = onDone) {
        Text(
          text = "Done",
          style = typography.labelLargeEmphasized,
          color = colors.primary,
        )
      }
    }

    if (scopedDossierName != null) {
      SfmStatusBadge(
        tone = SfmBadgeTone.Secondary,
        onClick = onClearScope,
      ) {
        Text(
          text = "In: $scopedDossierName",
          style = typography.labelSmallEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_close),
          contentDescription = "Remove collection filter",
          modifier = Modifier.size(14.dp),
        )
      }
    }
  }
}

@Composable
internal fun SearchZeroQueryContent(
  discovery: SearchDiscoverySnapshot,
  onSelectSuggestion: (String) -> Unit,
  modifier: Modifier = Modifier,
  scopedDossierName: String? = null,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    if (scopedDossierName == null && discovery.suggestions.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Try searching inside your files",
          style = typography.titleSmallEmphasized,
          color = colors.onSurfaceVariant,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          discovery.suggestions.forEach { suggestion ->
            SfmSuggestionChip(
              label = suggestion.query,
              onClick = { onSelectSuggestion(suggestion.query) },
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

    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.largeIncreased,
      color = colors.surfaceContainer,
      contentColor = colors.onSurfaceVariant,
    ) {
      Row(
        modifier = Modifier.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_sparkle),
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = formatPrivacyInventoryMessage(discovery, scopedDossierName = scopedDossierName),
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
internal fun SearchAskPromptChip(
  matchingFileCount: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val label = when {
    matchingFileCount == 1 -> "Ask AI about this file"
    matchingFileCount > 1 -> "Ask AI about these $matchingFileCount files"
    else -> "Ask on-device AI"
  }
  SfmTonalButton(
    onClick = onClick,
    modifier = modifier,
    containerColor = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
  ) {
    Icon(
      painter = painterResource(id = DesignR.drawable.ic_design_sparkle),
      contentDescription = null,
      tint = colors.primary,
      modifier = Modifier.size(16.dp),
    )
    Text(
      text = label,
      style = typography.labelLargeEmphasized,
    )
  }
}

@Composable
internal fun SearchAskLoadingCard(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  SfmHeroCard(
    modifier = modifier,
    containerColor = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
    title = { SfmHeroCardDefaults.Eyebrow("Answering on-device...") },
    supportingContent = {
      LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth(),
        color = colors.primary,
        trackColor = colors.onPrimaryContainer.copy(alpha = 0.16f),
      )
    },
  )
}

@Composable
internal fun SearchAskAnswerCard(
  answer: AskAnswer,
  onOpenDocument: (DocumentId) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val isError = answer.errorReason != null

  SfmHeroCard(
    modifier = modifier,
    containerColor = if (isError) colors.errorContainer else colors.primaryContainer,
    contentColor = if (isError) colors.onErrorContainer else colors.onPrimaryContainer,
    eyebrow = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          painter = painterResource(id = DesignR.drawable.ic_design_sparkle),
          contentDescription = null,
          tint = if (isError) colors.onErrorContainer else colors.primary,
          modifier = Modifier.size(16.dp),
        )
        SfmHeroCardDefaults.Eyebrow(if (isError) "Ask unavailable" else "Ask · On-device")
      }
    },
    title = {
      Text(
        text = answer.answer,
        style = typography.bodyMedium,
      )
    },
    supportingContent = if (answer.cards.isNotEmpty() || answer.citations.isNotEmpty()) {
      {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          answer.cards.forEach { card ->
            when (card) {
              is A2uiCard.Summary -> {
                if (card.summary.isNotBlank() || card.highlights.isNotEmpty()) {
                  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (card.title.isNotBlank()) {
                      Text(text = card.title, style = typography.titleSmallEmphasized)
                    }
                    if (card.summary.isNotBlank()) {
                      Text(text = card.summary, style = typography.bodySmall)
                    }
                    card.highlights.forEach { line ->
                      Text(text = "• $line", style = typography.bodySmall)
                    }
                  }
                }
              }
              is A2uiCard.FactCallout -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  if (card.title.isNotBlank()) {
                    Text(text = card.title, style = typography.titleSmallEmphasized)
                  }
                  Text(text = card.value, style = typography.bodyMedium)
                  if (card.subtitle.isNotBlank()) {
                    Text(text = card.subtitle, style = typography.bodySmall)
                  }
                }
              }
              is A2uiCard.Timeline -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  if (card.title.isNotBlank()) {
                    Text(text = card.title, style = typography.titleSmallEmphasized)
                  }
                  card.items.forEach { item ->
                    Text(text = "• ${item.dateLabel}: ${item.title}", style = typography.bodySmall)
                  }
                }
              }
              is A2uiCard.ComparisonTable -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  if (card.title.isNotBlank()) {
                    Text(text = card.title, style = typography.titleSmallEmphasized)
                  }
                  card.rows.forEach { row ->
                    Text(text = "• ${row.label}: ${row.valueA} vs ${row.valueB}", style = typography.bodySmall)
                  }
                }
              }
            }
          }
          if (answer.citations.isNotEmpty()) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              answer.citations.forEach { citation ->
                val pageSuffix = citation.pageNumber?.let { " · p.$it" }.orEmpty()
                Surface(
                  modifier = Modifier.clickable(role = Role.Button) { onOpenDocument(citation.documentId) },
                  shape = CircleShape,
                  color = colors.surfaceContainerLowest.copy(alpha = 0.85f),
                  contentColor = colors.onSurface,
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    Text(
                      text = "${citation.displayName}$pageSuffix",
                      style = typography.labelSmallEmphasized,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                      painter = painterResource(id = DesignR.drawable.ic_design_open_in_new),
                      contentDescription = null,
                      modifier = Modifier.size(12.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }
    } else {
      null
    },
  )
}

@Composable
internal fun SearchResultRow(
  item: SearchResultItemUiModel,
  query: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val highlightBg = colors.primaryContainer
  val highlightFg = colors.onPrimaryContainer
  val highlightedSnippet = remember(item.snippet, query, highlightBg, highlightFg) {
    item.snippet?.let { highlightQueryTerms(it, query, highlightBg, highlightFg) }
  }
  val metaText = buildList {
    add(item.sourceLabel)
    item.sizeBytes?.let { add(formatByteSize(it)) }
  }.joinToString(" · ")

  SfmListItemCard(
    modifier = modifier,
    onClick = onClick,
    containerColor = colors.surfaceContainerLowest,
    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
    leadingContent = {
      SfmFileThumbnail(
        file = item.file,
        displayName = item.displayName,
        documentType = item.documentType,
        lastModifiedEpochMillis = item.lastModifiedEpochMillis ?: 0L,
        sizeBytes = item.sizeBytes ?: 0L,
        modifier = Modifier.size(40.dp),
      )
    },
    headlineContent = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        SfmFileRowDefaults.Title(
          text = item.displayName,
          modifier = Modifier.weight(1f),
        )
        if (item.isContentMatch) {
          when {
            item.documentType == DocumentType.IMAGE -> {
              SfmStatusBadge(tone = SfmBadgeTone.Warning) {
                Text(text = "OCR", style = typography.labelSmallEmphasized)
              }
            }
            item.pageNumber != null -> {
              SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
                Text(text = "Page ${item.pageNumber}", style = typography.labelSmallEmphasized)
              }
            }
          }
        }
      }
    },
    supportingContent = {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (highlightedSnippet != null) {
          Text(
            text = highlightedSnippet,
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = metaText,
          style = typography.labelSmall,
          color = colors.onSurfaceVariant.copy(alpha = 0.85f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    },
  )
}

internal fun formatPrivacyInventoryMessage(
  discovery: SearchDiscoverySnapshot,
  scopedDossierName: String? = null,
): String {
  if (scopedDossierName != null) {
    return "Searches and asks inside $scopedDossierName on-device. Nothing leaves your phone."
  }
  val summary = formatSearchableInventorySummary(
    searchableDocumentCount = discovery.searchableDocumentCount,
    searchableImageCount = discovery.searchableImageCount,
  )
  if (summary.isEmpty()) {
    return "Search matches filenames right away, and file text as indexing finishes. Nothing leaves your phone."
  }
  return "Searches inside $summary on-device. Nothing leaves your phone."
}

internal fun highlightQueryTerms(
  snippet: String,
  query: String,
  highlightBackground: androidx.compose.ui.graphics.Color,
  highlightColor: androidx.compose.ui.graphics.Color,
): AnnotatedString {
  val terms = query.trim()
    .split(Regex("\\s+"))
    .filter { it.length >= 2 }
    .distinctBy { it.lowercase(Locale.ROOT) }
  if (terms.isEmpty()) return AnnotatedString(snippet)
  val regex = Regex(terms.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
  return buildAnnotatedString {
    append(snippet)
    regex.findAll(snippet).forEach { match ->
      addStyle(
        style = SpanStyle(
          background = highlightBackground,
          color = highlightColor,
          fontWeight = FontWeight.SemiBold,
        ),
        start = match.range.first,
        end = match.range.last + 1,
      )
    }
  }
}
