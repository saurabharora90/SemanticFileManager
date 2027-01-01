package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexFingerprint
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import kotlinx.coroutines.flow.Flow

internal class IndexedDocument(
  val metadata: DocumentMetadata,
  val documentVector: FloatArray?,
  val extractedNumbers: Set<String> = emptySet(),
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is IndexedDocument) return false
    return metadata == other.metadata &&
      extractedNumbers == other.extractedNumbers &&
      documentVector.contentEquals(other.documentVector)
  }

  override fun hashCode(): Int {
    var result = metadata.hashCode()
    result = 31 * result + (documentVector?.contentHashCode() ?: 0)
    result = 31 * result + extractedNumbers.hashCode()
    return result
  }
}

internal class IndexedChunk(val chunk: DocumentChunk, val vector: FloatArray?) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is IndexedChunk) return false
    return chunk == other.chunk && vector.contentEquals(other.vector)
  }

  override fun hashCode(): Int = 31 * chunk.hashCode() + (vector?.contentHashCode() ?: 0)
}

/** Vector-free chunk text projection for BM25 keyword search and dossier labeling. */
internal data class ChunkText(val documentId: DocumentId, val pageNumber: Int, val chunkIndex: Int, val text: String)

/**
 * Persistence and vector-search boundary for the semantic index, backed by ObjectBox HNSW (`COSINE`).
 */
internal interface IndexStore {
  fun readFingerprint(): IndexFingerprint?
  fun writeFingerprint(fingerprint: IndexFingerprint)

  fun getAllDocuments(): List<IndexedDocument>
  fun getAllDocumentMetadata(): List<DocumentMetadata>
  fun getDocument(id: DocumentId): IndexedDocument?
  fun upsertDocument(
    document: IndexedDocument,
    chunks: List<IndexedChunk>,
    deadlines: List<Insight.Deadline>? = null,
  )
  fun updateDocumentSha256(id: DocumentId, sha256: String)
  fun updateDocumentSha256Batch(updates: Map<DocumentId, String>)
  fun removeDocument(id: DocumentId)
  fun removeDocuments(ids: Collection<DocumentId>)

  /**
   * Approximate nearest-neighbor vector search returning `(chunkText, cosineSimilarity)` pairs
   * ordered by descending similarity.
   */
  fun nearestChunks(queryVector: FloatArray, maxResults: Int): List<Pair<ChunkText, Float>>

  fun totalChunkCount(): Long
  fun findKeywordCandidateChunks(
    terms: List<String>,
    matchingDocIds: Set<DocumentId>,
    maxResults: Int,
    allowedDocIds: Set<DocumentId>? = null,
  ): List<ChunkText>
  fun getDocumentIdsWithChunks(ids: Set<DocumentId>): Set<DocumentId>
  fun getLeadingChunkTextsByDocument(maxChunksPerDoc: Int = 2): Map<DocumentId, List<String>>
  fun getLeadingChunkTextsForDocuments(
    ids: Set<DocumentId>,
    maxChunksPerDoc: Int = 2,
  ): Map<DocumentId, List<String>>
  fun observeIndexChanges(): Flow<Unit>

  fun observeInsights(): Flow<List<Insight>>
  fun getAllInsights(): List<Insight>
  fun replaceInsights(insights: List<Insight>)
  fun updateInsights(transform: (List<Insight>) -> List<Insight>): List<Insight>
  fun updateInsightStatus(id: InsightId, status: InsightStatus)
  fun markInsightsSeen(ids: Collection<InsightId>)
  fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long)

  fun observeDossiers(): Flow<List<Dossier>>
  fun getAllDossiers(): List<Dossier>
  fun replaceDossiers(dossiers: List<Dossier>)
  fun updateDossiers(transform: (List<Dossier>) -> List<Dossier>): List<Dossier>

  fun getDocumentMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata>

  fun getIndexStats(): IndexStats

  /** Clears document, chunk, and fingerprint boxes while preserving user-owned dossiers and insights. */
  fun clearIndexForReindex()

  fun clearAll()
}
