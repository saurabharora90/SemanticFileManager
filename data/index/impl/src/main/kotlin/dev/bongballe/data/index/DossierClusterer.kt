package dev.bongballe.data.index

import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.Dossier

internal interface DossierClusterer {
  fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier>
}

internal object NoOpDossierClusterer : DossierClusterer {
  override fun buildDossiers(
    documents: List<IndexedDocument>,
    chunksByDoc: Map<DocumentId, List<IndexedChunk>>,
    existingDossiers: List<Dossier>,
  ): List<Dossier> = existingDossiers
}
