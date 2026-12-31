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
  private const val MAX_COLLECTION_CANDIDATES = 2
  private const val MAX_OCR_CANDIDATES = 2
  private const val MAX_OCR_DOC_FREQUENCY = 3
  private const val MAX_TEXT_DOC_FREQUENCY = 4
  private val DIGIT_RUN_REGEX = Regex("\\d{3,}")

  fun build(
    documents: List<DocumentMetadata>,
    dossiers: List<Dossier>,
    leadingChunks: Map<DocumentId, List<String>>,
    maxSuggestions: Int,
  ): SearchDiscoverySnapshot {
    val indexedDocs = documents.filter {
      !it.isTrashed && it.extractionStatus == ExtractionStatus.INDEXED
    }
    val imageDocs = indexedDocs.filter { it.type == DocumentType.IMAGE }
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
      .take(MAX_COLLECTION_CANDIDATES)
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
      val docTokens = chunks
        .asSequence()
        .flatMap { chunk -> DossierNamingRules.tokenizeMeaningful(chunk).asSequence() }
        .filter(::isSafeSuggestionToken)
        .toSet()
      for (token in docTokens) {
        val current = statsByToken[token]
        if (current == null) {
          statsByToken[token] = TokenStat(
            token = token,
            docFreq = 1,
            latestModifiedMillis = doc.lastModifiedEpochMillis,
          )
        } else {
          statsByToken[token] = current.copy(
            docFreq = current.docFreq + 1,
            latestModifiedMillis = maxOf(current.latestModifiedMillis, doc.lastModifiedEpochMillis),
          )
        }
      }
    }

    return statsByToken.values
      .sortedWith(
        compareByDescending<TokenStat> { it.docFreq in 1..preferredMaxDocFreq }
          .thenByDescending {
            if (source == SearchSuggestionSource.DOCUMENT && it.docFreq in 1..preferredMaxDocFreq) {
              it.docFreq
            } else {
              0
            }
          }
          .thenBy { if (source == SearchSuggestionSource.OCR_IMAGE) it.docFreq else 0 }
          .thenByDescending { it.latestModifiedMillis }
          .thenBy { it.token },
      )
      .take(limit)
      .map { SearchSuggestion(query = it.token, source = source) }
  }

  private fun isSafeSuggestionToken(token: String): Boolean =
    token.length >= MIN_TOKEN_LENGTH && !DIGIT_RUN_REGEX.containsMatchIn(token)

  private data class TokenStat(val token: String, val docFreq: Int, val latestModifiedMillis: Long)
}
