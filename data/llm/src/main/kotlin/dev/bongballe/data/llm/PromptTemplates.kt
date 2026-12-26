package dev.bongballe.data.llm

import dev.bongballe.libs.model.SearchHit

internal object PromptTemplates {

  private const val MAX_CONTEXT_HITS = 5
  private const val MAX_SNIPPET_CHARS = 500
  private const val MAX_COMPARE_CHARS = 2500
  private const val MAX_DOSSIER_NAME_WORDS = 5
  private val CITATION_REGEX = Regex("\\[(\\d{1,2})]")

  fun buildAskPrompt(query: String, hits: List<SearchHit>): Pair<String, List<Citation>> {
    val selected = hits.take(MAX_CONTEXT_HITS)
    val citations = selected.mapIndexed { idx, hit ->
      Citation(
        index = idx + 1,
        documentId = hit.documentId,
        displayName = hit.displayName,
        pageNumber = hit.pageNumber,
      )
    }

    val contextBlock = buildString {
      selected.forEachIndexed { idx, hit ->
        val pageLabel = " (page ${hit.pageNumber})"
        appendLine("[${idx + 1}] ${hit.displayName}$pageLabel:")
        appendLine(hit.snippet.trim().take(MAX_SNIPPET_CHARS))
        appendLine()
      }
    }

    val prompt = buildString {
      appendLine("Answer the user's question using ONLY the document excerpts below.")
      appendLine("Cite sources inline with [1], [2], etc. matching the excerpt numbers.")
      appendLine("If the excerpts do not contain the answer, reply: I could not find that in your documents.")
      appendLine()
      appendLine("Excerpts:")
      append(contextBlock)
      appendLine("Question: ${query.trim()}")
      append("Answer:")
    }

    return prompt to citations
  }

  fun extractCitedSources(answerText: String, availableCitations: List<Citation>): List<Citation> {
    if (answerText.isBlank() || availableCitations.isEmpty()) return emptyList()
    val byIndex = availableCitations.associateBy { it.index }
    val seen = LinkedHashSet<Citation>()
    for (match in CITATION_REGEX.findAll(answerText)) {
      val idx = match.groupValues[1].toIntOrNull() ?: continue
      byIndex[idx]?.let { seen.add(it) }
    }
    return seen.toList()
  }

  fun buildDossierNamingPrompt(documentSnippets: List<Pair<String, String>>): String = buildString {
    appendLine("Generate a concise 2 to 4 word folder title for these related personal documents.")
    appendLine("Reply with ONLY the title, no quotes, no punctuation, no explanation.")
    appendLine()
    documentSnippets.take(MAX_CONTEXT_HITS).forEachIndexed { idx, (name, snippet) ->
      appendLine("${idx + 1}. $name: ${snippet.trim().take(200)}")
    }
    append("Title:")
  }

  fun sanitizeDossierName(raw: String, fallback: String): String {
    val firstLine = raw.lineSequence()
      .map { it.trim() }
      .firstOrNull { it.isNotEmpty() }
      .orEmpty()
    val cleaned = firstLine
      .removePrefix("Title:")
      .trim()
      .trim('"', '\'', '`', '*', '-', '.', ':')
      .replace(Regex("\\s+"), " ")
    if (cleaned.isBlank()) return fallback
    val words = cleaned.split(' ').take(MAX_DOSSIER_NAME_WORDS)
    return words.joinToString(" ").ifBlank { fallback }
  }

  fun buildComparisonPrompt(
    previousName: String,
    previousText: String,
    latestName: String,
    latestText: String,
  ): String = buildString {
    appendLine("Compare the two document versions below.")
    appendLine("First write a 1-sentence summary, then list key changes as bullet lines starting with '- '.")
    appendLine()
    appendLine("Previous ($previousName):")
    appendLine(previousText.trim().take(MAX_COMPARE_CHARS))
    appendLine()
    appendLine("Latest ($latestName):")
    appendLine(latestText.trim().take(MAX_COMPARE_CHARS))
    append("Comparison:")
  }

  fun parseComparison(raw: String): DocumentComparison {
    val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.isEmpty()) {
      return DocumentComparison(summary = "No differences detected.", keyChanges = emptyList())
    }
    val bullets = mutableListOf<String>()
    val summaryLines = mutableListOf<String>()
    for (line in lines) {
      if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")) {
        val cleaned = line.drop(2).trim()
        if (cleaned.isNotEmpty()) bullets.add(cleaned)
      } else {
        summaryLines.add(line)
      }
    }
    val summary = summaryLines.joinToString(" ").ifBlank {
      bullets.firstOrNull() ?: "No differences detected."
    }
    return DocumentComparison(summary = summary, keyChanges = bullets)
  }
}
