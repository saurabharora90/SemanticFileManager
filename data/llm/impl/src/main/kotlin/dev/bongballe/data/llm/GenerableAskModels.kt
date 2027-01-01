package dev.bongballe.data.llm

import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import dev.bongballe.libs.model.A2uiCard
import dev.bongballe.libs.model.A2uiComparisonRow
import dev.bongballe.libs.model.A2uiTimelineItem
import dev.bongballe.libs.model.AskUiResponse
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

@Generable(description = "Grounded document answer with optional structured UI cards.")
data class GenerableAskResponse(
  @Guide(description = "Direct answer grounded only in the sources, citing inline like [1].")
  val answer: String,
  @Guide(description = "Up to 2 structured cards for key facts, dates, or comparisons.", minItems = 0, maxItems = 2)
  val cards: List<GenerableAskCard>,
)

@Generable(description = "Structured UI card for an answer.")
data class GenerableAskCard(
  @Guide(description = "Card type.", enumValues = ["summary", "fact", "timeline", "comparison"])
  val kind: String,
  @Guide(description = "Short heading (2 to 6 words).")
  val title: String,
  @Guide(description = "Key value for fact cards, or brief summary for summary cards.")
  val primaryText: String?,
  @Guide(description = "Short subtitle for fact cards, or first column header for comparison cards.")
  val secondaryText: String?,
  @Guide(description = "Second column header for comparison cards.")
  val tertiaryText: String?,
  @Guide(description = "Bullet highlights, timeline entries, or comparison rows.", minItems = 0, maxItems = 5)
  val items: List<GenerableCardItem>,
  @Guide(description = "1-based source indices used in this card.", minItems = 0, maxItems = 4)
  val citations: List<Int>,
)

@Generable(description = "A bullet item, timeline entry, or comparison row.")
data class GenerableCardItem(
  @Guide(description = "Bullet text, row label, or readable date like Nov 15, 2026.")
  val label: String,
  @Guide(description = "First column value, or timeline event title.")
  val value: String?,
  @Guide(description = "Second column value for comparisons, or ISO date YYYY-MM-DD for deadlines.")
  val extra: String?,
)

internal fun GenerableAskResponse.toAskUiResponseOrNull(): AskUiResponse? {
  val trimmedAnswer = answer.trim()
  val mappedCards = cards.mapNotNull { it.toA2uiCardOrNull() }
  if (trimmedAnswer.isBlank() && mappedCards.isEmpty()) {
    return null
  }
  return AskUiResponse(answer = trimmedAnswer, cards = mappedCards)
}

private fun GenerableAskCard.toA2uiCardOrNull(): A2uiCard? {
  val normalizedKind = kind.trim().lowercase(Locale.ROOT)
  val cleanTitle = title.trim()
  val positiveCitations = citations.filter { it >= 1 }.distinct()
  return when (normalizedKind) {
    "fact", "fact_callout" -> {
      val value = primaryText?.trim().orEmpty()
      if (value.isBlank()) {
        null
      } else {
        A2uiCard.FactCallout(
          title = cleanTitle.ifBlank { "Key fact" },
          value = value,
          subtitle = secondaryText?.trim().orEmpty(),
          citations = positiveCitations,
        )
      }
    }
    "timeline" -> {
      val timelineItems = items.mapNotNull { item ->
        val rawLabel = item.label.trim()
        val rawValue = item.value?.trim().orEmpty()
        val isoDate = normalizeIsoDate(item.extra)
        when {
          rawLabel.isNotBlank() && rawValue.isNotBlank() -> A2uiTimelineItem(
            dateLabel = rawLabel,
            title = rawValue,
            isoDate = isoDate,
          )
          rawLabel.isNotBlank() && isoDate != null -> A2uiTimelineItem(
            dateLabel = isoDate,
            title = rawLabel,
            isoDate = isoDate,
          )
          else -> null
        }
      }
      if (timelineItems.isEmpty()) {
        null
      } else {
        A2uiCard.Timeline(
          title = cleanTitle.ifBlank { "Key dates" },
          items = timelineItems,
          citations = positiveCitations,
        )
      }
    }
    "comparison", "comparison_table" -> {
      val rows = items.mapNotNull { item ->
        val label = item.label.trim()
        val valueA = item.value?.trim().orEmpty()
        val valueB = item.extra?.trim().orEmpty()
        if (label.isBlank() || (valueA.isBlank() && valueB.isBlank())) {
          null
        } else {
          A2uiComparisonRow(label = label, valueA = valueA, valueB = valueB)
        }
      }
      if (rows.isEmpty()) {
        null
      } else {
        A2uiCard.ComparisonTable(
          title = cleanTitle.ifBlank { "Comparison" },
          columnA = secondaryText?.trim().orEmpty().ifBlank { "Version A" },
          columnB = tertiaryText?.trim().orEmpty().ifBlank { "Version B" },
          rows = rows,
          citations = positiveCitations,
        )
      }
    }
    else -> {
      val summary = primaryText?.trim().orEmpty()
      val highlights = items.mapNotNull { item ->
        val label = item.label.trim()
        val value = item.value?.trim().orEmpty()
        when {
          label.isBlank() -> null
          value.isNotBlank() -> "$label: $value"
          else -> label
        }
      }
      if (summary.isBlank() && highlights.isEmpty()) {
        null
      } else {
        A2uiCard.Summary(
          title = cleanTitle,
          summary = summary,
          highlights = highlights,
          citations = positiveCitations,
        )
      }
    }
  }
}

private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

internal fun normalizeIsoDate(raw: String?): String? {
  val trimmed = raw?.trim().orEmpty()
  if (!ISO_DATE_REGEX.matches(trimmed)) return null
  return try {
    LocalDate.parse(trimmed)
    trimmed
  } catch (_: DateTimeParseException) {
    null
  }
}
