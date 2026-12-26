package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * Groups indexed documents into virtual Living Dossiers without moving files on disk.
 * The real embedding-centroid + clustering implementation will plug in here once EmbeddingGemma
 * is wired in `:data:embedding`.
 */
internal interface DossierClusterer {
  fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier>
}

@ContributesBinding(AppScope::class)
@Inject
internal class NoOpDossierClusterer : DossierClusterer {
  override fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier> = existingDossiers
}
