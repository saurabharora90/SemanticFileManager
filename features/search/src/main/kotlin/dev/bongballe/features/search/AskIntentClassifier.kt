package dev.bongballe.features.search

import java.util.Locale

internal object AskIntentClassifier {
  private val FILENAME_EXTENSION_REGEX = Regex(
    """\.(pdf|docx?|txt|md|png|jpe?g|webp|heic|csv|xlsx?|pptx?|zip)\b""",
    RegexOption.IGNORE_CASE,
  )

  private val QUESTION_MARKS = setOf('?', '\u00BF', '\u061F', '\uFF1F')
  private val WHITESPACE_REGEX = Regex("\\s+")

  private val QUESTION_OR_TASK_PREFIXES = setOf(
    "when",
    "what",
    "who",
    "where",
    "why",
    "how",
    "which",
    "whose",
    "is",
    "are",
    "was",
    "were",
    "do",
    "does",
    "did",
    "can",
    "could",
    "should",
    "will",
    "would",
    "summarize",
    "summarise",
    "compare",
    "explain",
    "list",
    "show",
    "tell",
    "find",
  )

  private const val MIN_NATURAL_LANGUAGE_WORDS = 4
  private const val MIN_CJK_ASK_CHARS = 8

  fun isAskIntent(query: String, isCollectionScoped: Boolean): Boolean {
    val trimmed = query.trim()
    if (trimmed.length < SearchUiState.MIN_ASK_QUERY_LENGTH) return false
    if (isCollectionScoped) return true
    if (trimmed.any { it in QUESTION_MARKS }) return true

    val words = trimmed.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
    if (words.size == 1 && FILENAME_EXTENSION_REGEX.containsMatchIn(words.single())) {
      return false
    }
    if (words.size >= MIN_NATURAL_LANGUAGE_WORDS) return true

    if (words.size >= 2) {
      val firstWord = words.first().lowercase(Locale.ROOT).trimStart('"', '\'', '(', '[')
      if (firstWord in QUESTION_OR_TASK_PREFIXES) return true
    }

    if (countCjkScriptChars(trimmed) >= MIN_CJK_ASK_CHARS) {
      return true
    }

    return false
  }

  private fun countCjkScriptChars(text: String): Int = text.count { ch ->
    val block = Character.UnicodeBlock.of(ch)
    block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
      block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
      block == Character.UnicodeBlock.HIRAGANA ||
      block == Character.UnicodeBlock.KATAKANA ||
      block == Character.UnicodeBlock.HANGUL_SYLLABLES
  }
}
