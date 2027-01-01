package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.ExtractionStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchSuggestion
import dev.bongballe.libs.model.SearchSuggestionSource

/**
 * Pure, deterministic builder for searchable inventory counts and personalized on-device search
 * suggestions derived from non-trashed indexed Collections, OCR images, and documents.
 */
internal object SearchSuggestionBuilder {

  private const val MIN_TOKEN_LENGTH = 4
  private const val MAX_TOKEN_LENGTH = 20
  private const val MAX_OCR_CANDIDATES = 2
  private const val MAX_OCR_DOC_FREQUENCY = 3
  private const val MAX_TEXT_DOC_FREQUENCY = 4

  private val PROSE_STOPWORDS = setOf(
    "about", "above", "account", "across", "after", "again", "against", "almost", "along", "already",
    "also", "always", "among", "another", "back", "because", "been", "before", "being", "below",
    "between", "both", "button", "cancel", "change", "check", "click", "close", "come", "could",
    "delete", "does", "done", "down", "during", "each", "email", "enter", "even", "every", "first",
    "found", "full", "getting", "give", "going", "good", "great", "help", "here", "home", "however",
    "info", "into", "just", "keep", "know", "last", "later", "learn", "left", "less", "like", "line",
    "link", "list", "loading", "login", "logout", "long", "look", "made", "make", "many", "menu",
    "message", "might", "more", "most", "much", "must", "need", "never", "next", "none", "nothing",
    "number", "once", "only", "open", "option", "options", "other", "others", "over", "page", "part",
    "please", "press", "privacy", "read", "right", "same", "save", "saved", "screen", "scroll",
    "search", "second", "select", "send", "sending", "sent", "settings", "shall", "should", "show",
    "sign", "since", "size", "some", "start", "state", "still", "stop", "such", "support", "sure",
    "system", "take", "tap", "terms", "thank", "thanks", "that", "their", "them", "then", "there",
    "these", "they", "thing", "things", "think", "this", "those", "though", "through", "time", "today",
    "total", "under", "until", "update", "updated", "user", "using", "value", "very", "view", "want",
    "well", "were", "what", "when", "where", "which", "while", "will", "with", "within", "without",
    "word", "work", "would", "year", "years", "your",
  )

  fun build(
    documents: List<DocumentMetadata>,
    dossiers: List<Dossier>,
    leadingChunks: Map<DocumentId, List<String>>,
    maxSuggestions: Int,
    imageIdsWithText: Set<DocumentId> = leadingChunks.filterValues { it.isNotEmpty() }.keys,
  ): SearchDiscoverySnapshot {
    val indexedDocs = documents.filter {
      !it.isTrashed && it.extractionStatus == ExtractionStatus.INDEXED
    }
    val imageDocs = indexedDocs.filter { it.type == DocumentType.IMAGE && it.id in imageIdsWithText }
    val textDocs = indexedDocs.filter {
      it.type == DocumentType.PDF ||
        it.type == DocumentType.DOCX ||
        it.type == DocumentType.TEXT ||
        it.type == DocumentType.MARKDOWN
    }

    if (maxSuggestions <= 0) {
      return SearchDiscoverySnapshot(
        searchableDocumentCount = textDocs.size,
        searchableImageCount = imageDocs.size,
        suggestions = emptyList(),
      )
    }

    val seenKeys = HashSet<String>()
    val collectionCandidates = buildCollectionSuggestions(dossiers)
    val ocrCandidates = buildChunkTermSuggestions(
      docs = imageDocs,
      leadingChunks = leadingChunks,
      source = SearchSuggestionSource.OCR_IMAGE,
      preferredMaxDocFreq = MAX_OCR_DOC_FREQUENCY,
      limit = MAX_OCR_CANDIDATES,
    )
    val documentCandidates = buildChunkTermSuggestions(
      docs = textDocs,
      leadingChunks = leadingChunks,
      source = SearchSuggestionSource.DOCUMENT,
      preferredMaxDocFreq = MAX_TEXT_DOC_FREQUENCY,
      limit = maxSuggestions,
    )

    val ordered = ArrayList<SearchSuggestion>(maxSuggestions)
    fun addIfNew(candidate: SearchSuggestion?) {
      if (candidate == null || ordered.size >= maxSuggestions) return
      val key = DossierNamingRules.canonicalDossierLabelKey(candidate.query)
      if (key.isNotEmpty() && seenKeys.add(key)) {
        ordered.add(candidate)
      }
    }

    // Interleave: Collection #1, OCR image #1, Collection #2, Document #1, then remaining.
    addIfNew(collectionCandidates.getOrNull(0))
    addIfNew(ocrCandidates.getOrNull(0))
    addIfNew(collectionCandidates.getOrNull(1))
    addIfNew(documentCandidates.getOrNull(0))
    for (candidate in ocrCandidates.drop(1) + documentCandidates.drop(1) + collectionCandidates.drop(2)) {
      addIfNew(candidate)
    }

    return SearchDiscoverySnapshot(
      searchableDocumentCount = textDocs.size,
      searchableImageCount = imageDocs.size,
      suggestions = ordered,
    )
  }

  private fun buildCollectionSuggestions(dossiers: List<Dossier>): List<SearchSuggestion> =
    dossiers
      .asSequence()
      .filter { it.documentIds.isNotEmpty() && !DossierNamingRules.isGenericDossierLabel(it.name) }
      .sortedWith(
        compareByDescending<Dossier> { it.isPinned }
          .thenByDescending { it.documentIds.size }
          .thenBy { it.name.lowercase() },
      )
      .map { SearchSuggestion(query = it.name.trim(), source = SearchSuggestionSource.COLLECTION) }
      .toList()

  private fun buildChunkTermSuggestions(
    docs: List<DocumentMetadata>,
    leadingChunks: Map<DocumentId, List<String>>,
    source: SearchSuggestionSource,
    preferredMaxDocFreq: Int,
    limit: Int,
  ): List<SearchSuggestion> {
    if (docs.isEmpty() || limit <= 0) return emptyList()
    val statsByToken = HashMap<String, TokenStat>()
    for (doc in docs) {
      val chunks = leadingChunks[doc.id].orEmpty()
      if (chunks.isEmpty()) continue
      val filenameTokens = DossierNamingRules.meaningfulFilenameTokens(doc.displayName).toSet()
      val countsInDoc = HashMap<String, Int>()
      for (chunk in chunks) {
        for (token in DossierNamingRules.tokenizeMeaningful(chunk)) {
          if (isSafeSuggestionToken(token)) {
            countsInDoc[token] = (countsInDoc[token] ?: 0) + 1
          }
        }
      }
      for ((token, docCount) in countsInDoc) {
        val corroborated = token in filenameTokens
        val current = statsByToken[token]
        if (current == null) {
          statsByToken[token] = TokenStat(
            token = token,
            docFreq = 1,
            totalCount = docCount,
            inFilename = corroborated,
            latestModifiedMillis = doc.lastModifiedEpochMillis,
          )
        } else {
          statsByToken[token] = current.copy(
            docFreq = current.docFreq + 1,
            totalCount = current.totalCount + docCount,
            inFilename = current.inFilename || corroborated,
            latestModifiedMillis = maxOf(current.latestModifiedMillis, doc.lastModifiedEpochMillis),
          )
        }
      }
    }

    return statsByToken.values
      .asSequence()
      .filter { it.docFreq >= 2 || it.totalCount >= 2 || it.inFilename }
      .sortedWith(
        compareByDescending<TokenStat> { it.docFreq in 2..preferredMaxDocFreq }
          .thenByDescending { if (it.docFreq in 2..preferredMaxDocFreq) it.docFreq else 0 }
          .thenByDescending { it.inFilename }
          .thenByDescending { it.totalCount }
          .thenByDescending { it.latestModifiedMillis }
          .thenBy { it.token },
      )
      .take(limit)
      .map { SearchSuggestion(query = it.token, source = source) }
      .toList()
  }

  private fun isSafeSuggestionToken(token: String): Boolean =
    token.length in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH &&
      token.all(Char::isLetter) &&
      token !in PROSE_STOPWORDS

  private data class TokenStat(
    val token: String,
    val docFreq: Int,
    val totalCount: Int,
    val inFilename: Boolean,
    val latestModifiedMillis: Long,
  )
}
