package dev.bongballe.data.testing.fakes

import dev.bongballe.data.index.DocumentCatalogRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierLabelContext
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.InsightId
import dev.bongballe.libs.model.InsightStatus
import dev.bongballe.libs.model.SearchDiscoverySnapshot
import dev.bongballe.libs.model.SearchHit
import dev.bongballe.libs.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

open class FakeIndexSyncTrigger : IndexSyncTrigger {
  var immediateSyncRequests = 0
  var fullSyncRequests = 0

  override fun requestImmediateSync() {
    immediateSyncRequests++
  }

  override fun requestFullSync() {
    fullSyncRequests++
  }
}

open class FakeDocumentIndexer(
  initialProgress: IndexProgress = IndexProgress.Idle,
  var stats: IndexStats = IndexStats(),
  var indexedMetadata: List<DocumentMetadata> = emptyList(),
) : DocumentIndexer {
  val mutableProgress = MutableStateFlow(initialProgress)
  override val progress: StateFlow<IndexProgress> = mutableProgress
  var syncCalls = 0
  var wipeCalls = 0

  override suspend fun sync(
    excludedRelativeDirs: Set<String>,
    nowEpochMillis: Long,
    syncMode: IndexSyncMode,
    ocrEnabled: Boolean,
    preferencesProvider: (suspend () -> UserPreferences)?,
    clockMillis: (() -> Long)?,
    onProgress: (IndexProgress) -> Unit,
  ): IndexProgress.Completed {
    syncCalls++
    val completed = IndexProgress.Completed(indexedCount = 0, skippedCount = 0, removedCount = 0)
    mutableProgress.value = completed
    onProgress(completed)
    return completed
  }

  override suspend fun getIndexedMetadata(): List<DocumentMetadata> = indexedMetadata

  override suspend fun getStats(): IndexStats = stats

  override suspend fun wipeIndex() {
    wipeCalls++
    mutableProgress.value = IndexProgress.Idle
  }
}

open class FakeInsightRepository(initial: List<Insight> = emptyList()) : InsightRepository {
  val insights = MutableStateFlow(initial)
  val statusUpdates = mutableListOf<Pair<InsightId, InsightStatus>>()
  val notifiedUpdates = mutableListOf<Pair<InsightId, Long>>()

  override fun observeInsights(includeDismissed: Boolean): Flow<List<Insight>> =
    insights.map { list ->
      if (includeDismissed) {
        list
      } else {
        list.filter { it.status != InsightStatus.DISMISSED && it.status != InsightStatus.DONE }
      }
    }

  override suspend fun updateStatus(id: InsightId, status: InsightStatus) {
    statusUpdates.add(id to status)
    insights.update { list ->
      list.map { insight ->
        if (insight.id != id) {
          insight
        } else {
          when (insight) {
            is Insight.Deadline -> insight.copy(status = status)
            is Insight.Duplicate -> insight.copy(status = status)
            is Insight.StorageSavings -> insight.copy(status = status)
          }
        }
      }
    }
  }

  override suspend fun markInsightsSeen(ids: Collection<InsightId>) {
    if (ids.isEmpty()) return
    val idSet = ids.toSet()
    val previous = insights.getAndUpdate { list ->
      list.map { insight ->
        if (insight.id in idSet && insight.status == InsightStatus.NEW) {
          when (insight) {
            is Insight.Deadline -> insight.copy(status = InsightStatus.SEEN)
            is Insight.Duplicate -> insight.copy(status = InsightStatus.SEEN)
            is Insight.StorageSavings -> insight.copy(status = InsightStatus.SEEN)
          }
        } else {
          insight
        }
      }
    }
    previous
      .filter { it.id in idSet && it.status == InsightStatus.NEW }
      .forEach { statusUpdates.add(it.id to InsightStatus.SEEN) }
  }

  override suspend fun markNotified(id: InsightId, notifiedAtEpochMillis: Long) {
    notifiedUpdates.add(id to notifiedAtEpochMillis)
    insights.update { list ->
      list.map { insight ->
        if (insight.id != id) {
          insight
        } else {
          when (insight) {
            is Insight.Deadline -> insight.copy(notifiedAtEpochMillis = notifiedAtEpochMillis)
            is Insight.Duplicate -> insight.copy(notifiedAtEpochMillis = notifiedAtEpochMillis)
            is Insight.StorageSavings -> insight.copy(notifiedAtEpochMillis = notifiedAtEpochMillis)
          }
        }
      }
    }
  }
}

open class FakeDossierRepository(initial: List<Dossier> = emptyList()) : DossierRepository {
  val dossiers = MutableStateFlow(initial)
  val enrichedLabels = mutableListOf<Pair<String, String>>()
  val markedAttempted = mutableListOf<String>()

  override fun observeDossiers(): Flow<List<Dossier>> = dossiers

  override suspend fun renameDossier(id: String, newName: String) {
    dossiers.update { list ->
      list.map { if (it.id == id) it.copy(name = newName, isUserRenamed = true) else it }
    }
  }

  override suspend fun setPinned(id: String, pinned: Boolean) {
    dossiers.update { list ->
      list.map { if (it.id == id) it.copy(isPinned = pinned) else it }
    }
  }

  override suspend fun mergeDossiers(sourceIds: List<String>, targetName: String): Dossier {
    val sources = dossiers.value.filter { it.id in sourceIds }
    val merged = Dossier(
      id = sourceIds.first(),
      name = targetName,
      documentIds = sources.flatMap { it.documentIds }.distinct(),
      isPinned = sources.any { it.isPinned },
      isUserRenamed = true,
      isUserEdited = true,
    )
    dossiers.update { list -> list.filterNot { it.id in sourceIds } + merged }
    return merged
  }

  override suspend fun createDossier(name: String, documentIds: List<DocumentId>): Dossier {
    val created = Dossier(
      id = "dossier-${dossiers.value.size + 1}",
      name = name,
      documentIds = documentIds.distinct(),
      isUserRenamed = true,
    )
    dossiers.update { it + created }
    return created
  }

  override suspend fun addDocumentToDossier(dossierId: String, documentId: DocumentId) {
    dossiers.update { list ->
      list.map { dossier ->
        if (dossier.id == dossierId) {
          dossier.copy(
            documentIds = (dossier.documentIds + documentId).distinct(),
            isUserEdited = true,
            excludedDocumentIds = dossier.excludedDocumentIds - documentId,
          )
        } else {
          dossier
        }
      }
    }
  }

  override suspend fun removeDocumentFromDossier(dossierId: String, documentId: DocumentId) {
    dossiers.update { list ->
      list.mapNotNull { dossier ->
        if (dossier.id != dossierId) {
          dossier
        } else {
          val remaining = dossier.documentIds.filterNot { it == documentId }
          if (remaining.isEmpty()) {
            null
          } else {
            dossier.copy(
              documentIds = remaining,
              isUserEdited = true,
              excludedDocumentIds = dossier.excludedDocumentIds + documentId,
            )
          }
        }
      }
    }
  }

  override suspend fun getLabelContext(
    documentIds: List<DocumentId>,
    maxDocs: Int,
    maxCharsPerDoc: Int,
  ): DossierLabelContext = DossierLabelContext(documentTitles = emptyList(), excerpts = emptyList())

  override suspend fun applyEnrichedLabel(id: String, suggestedName: String): Boolean {
    enrichedLabels.add(id to suggestedName)
    var updated = false
    dossiers.update { list ->
      list.map { dossier ->
        if (dossier.id == id && !dossier.isUserRenamed) {
          updated = true
          dossier.copy(name = suggestedName, isLlmLabeled = true, enrichmentAttempted = true)
        } else {
          dossier
        }
      }
    }
    return updated
  }

  override suspend fun markEnrichmentAttempted(id: String) {
    markedAttempted.add(id)
    dossiers.update { list ->
      list.map { if (it.id == id) it.copy(enrichmentAttempted = true) else it }
    }
  }
}

open class FakeSearchRepository(
  var instantResults: List<DocumentMetadata> = emptyList(),
  var semanticResults: List<SearchHit> = emptyList(),
  initialDiscovery: SearchDiscoverySnapshot = SearchDiscoverySnapshot(),
) : SearchRepository {
  val discovery = MutableStateFlow(initialDiscovery)
  var instantSearchCalls = 0
  var searchCalls = 0

  override suspend fun instantSearch(
    query: String,
    limit: Int,
    dossierId: String?,
  ): List<DocumentMetadata> {
    instantSearchCalls++
    return instantResults.take(limit)
  }

  override suspend fun search(
    query: String,
    limit: Int,
    minScore: Float,
    dossierId: String?,
  ): List<SearchHit> {
    searchCalls++
    return semanticResults.take(limit)
  }

  override fun observeSearchDiscovery(maxSuggestions: Int): Flow<SearchDiscoverySnapshot> = discovery
}

open class FakeDocumentCatalogRepository(var byId: Map<DocumentId, DocumentMetadata> = emptyMap()) :
  DocumentCatalogRepository {
  override suspend fun getMetadataByIds(ids: Set<DocumentId>): Map<DocumentId, DocumentMetadata> =
    byId.filterKeys { it in ids }
}
