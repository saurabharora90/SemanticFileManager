package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentChunk
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexFingerprint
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

internal class IndexedChunk(val chunk: DocumentChunk, val vector: FloatArray) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is IndexedChunk) return false
    return chunk == other.chunk && vector.contentEquals(other.vector)
  }

  override fun hashCode(): Int = 31 * chunk.hashCode() + vector.contentHashCode()
}

/**
 * Persistence and vector-search boundary for the semantic index, backed by ObjectBox HNSW (`COSINE`).
 */
internal interface IndexStore {
  fun readFingerprint(): IndexFingerprint?
  fun writeFingerprint(fingerprint: IndexFingerprint)

  fun getAllDocuments(): List<IndexedDocument>
  fun getDocument(id: DocumentId): IndexedDocument?
  fun upsertDocument(document: IndexedDocument, chunks: List<IndexedChunk>)
  fun removeDocument(id: DocumentId)

  /**
   * Approximate nearest-neighbor vector search returning `(chunk, cosineSimilarity)` pairs
   * ordered by descending similarity.
   */
  fun nearestChunks(queryVector: FloatArray, maxResults: Int): List<Pair<IndexedChunk, Float>>

  fun getChunksForDocument(id: DocumentId): List<IndexedChunk>

  fun observeInsights(): Flow<List<Insight>>
  fun getAllInsights(): List<Insight>
  fun replaceInsights(insights: List<Insight>)
  fun updateInsightStatus(id: InsightId, status: InsightStatus)
  fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long)

  fun observeDossiers(): Flow<List<Dossier>>
  fun getAllDossiers(): List<Dossier>
  fun replaceDossiers(dossiers: List<Dossier>)
  fun updateDossiers(transform: (List<Dossier>) -> List<Dossier>): List<Dossier>

  fun clearAll()
}
