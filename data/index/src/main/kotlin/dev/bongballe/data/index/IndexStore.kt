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

internal data class IndexedDocument(
  val metadata: DocumentMetadata,
  val documentVector: FloatArray?,
  val extractedNumbers: Set<String> = emptySet(),
)

internal data class IndexedChunk(val chunk: DocumentChunk, val vector: FloatArray)

/**
 * Persistence boundary for the semantic index. Backed by an atomic on-disk binary store today,
 * keeping ObjectBox HNSW swap-in isolated to a single implementation class.
 */
internal interface IndexStore {
  fun readFingerprint(): IndexFingerprint?
  fun writeFingerprint(fingerprint: IndexFingerprint)

  fun getAllDocuments(): List<IndexedDocument>
  fun getDocument(id: DocumentId): IndexedDocument?
  fun upsertDocument(document: IndexedDocument, chunks: List<IndexedChunk>)
  fun removeDocument(id: DocumentId)

  fun getAllChunks(): List<IndexedChunk>
  fun getChunksForDocument(id: DocumentId): List<IndexedChunk>

  fun observeInsights(): Flow<List<Insight>>
  fun getAllInsights(): List<Insight>
  fun upsertInsights(insights: List<Insight>)
  fun updateInsightStatus(id: InsightId, status: InsightStatus)
  fun markInsightNotified(id: InsightId, notifiedAtEpochMillis: Long)

  fun observeDossiers(): Flow<List<Dossier>>
  fun getAllDossiers(): List<Dossier>
  fun replaceDossiers(dossiers: List<Dossier>)

  fun clearAll()
}
