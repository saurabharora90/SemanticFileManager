package dev.bongballe.features.files

import dev.bongballe.data.files.DocumentTypeResolver
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.DocumentType
import dev.bongballe.libs.model.Dossier
import dev.bongballe.libs.model.Insight
import dev.bongballe.libs.model.TrashedDocument
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal data class RawDirectoryState(
  val directory: File,
  val isAtStorageRoot: Boolean = true,
  val breadcrumbs: List<BreadcrumbSegment> = emptyList(),
  val storageSummary: StorageSummary? = null,
  val rawFolders: List<FileEntryItem> = emptyList(),
  val rawFiles: List<FileEntryItem> = emptyList(),
  val isLoaded: Boolean = false,
)

internal data class ScannedCorpusState(
  val rawDocs: List<DocumentMetadata> = emptyList(),
  val hasLoadedFromDisk: Boolean = false,
  val snapshotVersion: Long = -1L,
  val isScanInFlight: Boolean = false,
  val scanRequestId: Long = 0L,
)

internal data class SemanticSourceState(
  val insights: List<Insight> = emptyList(),
  val dossiers: List<Dossier> = emptyList(),
)

internal data class PendingTrashOp(
  val opId: Long,
  val targetIds: Set<DocumentId>,
  val targetPaths: Set<String>,
  val dirPrefixes: Set<String>,
  val optimisticEntries: Map<DocumentId, TrashedEntryItem>,
)

internal data class PendingRestoreOp(val opId: Long, val targetIds: Set<DocumentId>)

internal data class MutationOverlayState(
  val diskTrashed: List<TrashedDocument> = emptyList(),
  val pendingTrashOps: Map<Long, PendingTrashOp> = emptyMap(),
  val pendingRestoreOps: Map<Long, PendingRestoreOp> = emptyMap(),
  val purgedDocIds: Set<DocumentId> = emptySet(),
  val purgedDirPrefixes: Set<String> = emptySet(),
  val inFlightMovedDirPaths: Set<String> = emptySet(),
  val inFlightMovedScanPaths: Set<String> = emptySet(),
)

internal data class FilesSourceState(
  val directory: RawDirectoryState,
  val scanned: ScannedCorpusState = ScannedCorpusState(),
  val semantic: SemanticSourceState = SemanticSourceState(),
  val mutations: MutationOverlayState = MutationOverlayState(),
  val sortOrder: FilesSortOrder = FilesSortOrder.NAME,
  val selectedType: FileTypeCategory? = null,
  val nowEpochMillis: Long,
)

internal data class FilesProjectionResult(
  val directory: File,
  val isAtStorageRoot: Boolean,
  val breadcrumbs: List<BreadcrumbSegment>,
  val storageSummary: StorageSummary?,
  val isDirectoryLoaded: Boolean,
  val folders: List<FileEntryItem>,
  val files: List<FileEntryItem>,
  val folderSizes: Map<String, Long>,
  val hasLoadedFromDisk: Boolean,
  val typeSummaries: List<BucketSummary<FileTypeCategory>>,
  val selectedType: FileTypeCategory?,
  val typeFiles: List<FileEntryItem>,
  val isLoadingTypeFiles: Boolean,
  val trashedItems: List<TrashedEntryItem>,
  val totalTrashBytes: Long,
  val dossiers: List<DossierCardUiModel>,
  val nowEpochMillis: Long,
)

internal data class ProjectionOutput(val result: FilesProjectionResult, val cache: FilesProjectionCache)

internal data class FilesProjectionCache(
  val corpus: CorpusCache? = null,
  val semantics: SemanticsCache? = null,
  val trash: TrashCache? = null,
  val dossiers: DossiersCache? = null,
  val directory: DirectoryCache? = null,
  val typeFiles: TypeFilesCache? = null,
) {
  companion object {
    val EMPTY = FilesProjectionCache()
  }
}

internal data class CorpusCache(
  val rawDocs: List<DocumentMetadata>,
  val inFlightTrashIds: Set<DocumentId>,
  val inFlightTrashPrefixes: Set<String>,
  val inFlightMovedScanPaths: Set<String>,
  val visibleDocs: List<DocumentMetadata>,
  val folderSizes: Map<String, Long>,
  val docsByCategory: Map<FileTypeCategory, List<DocumentMetadata>>,
  val typeSummaries: List<BucketSummary<FileTypeCategory>>,
  val metadataById: Map<DocumentId, DocumentMetadata>,
)

internal data class SemanticsCache(
  val insights: List<Insight>,
  val badgesNowEpochMillis: Long,
  val badges: Map<DocumentId, FileBadge>,
  val dossiers: List<Dossier>,
  val dossierNames: Map<DocumentId, String>,
)

internal data class TrashCache(
  val diskTrashed: List<TrashedDocument>,
  val pendingTrashOps: Map<Long, PendingTrashOp>,
  val pendingRestoreOps: Map<Long, PendingRestoreOp>,
  val trashNowEpochMillis: Long,
  val merged: List<TrashedEntryItem>,
  val totalTrashBytes: Long,
  val trashedDocIds: Set<DocumentId>,
)

internal data class DossiersCache(
  val metadataById: Map<DocumentId, DocumentMetadata>,
  val dossiers: List<Dossier>,
  val insights: List<Insight>,
  val badges: Map<DocumentId, FileBadge>,
  val dossierNames: Map<DocumentId, String>,
  val hiddenIds: Set<DocumentId>,
  val hiddenPrefixes: Set<String>,
  val inFlightRestoreIds: Set<DocumentId>,
  val dossiersNowEpochMillis: Long,
  val cards: List<DossierCardUiModel>,
)

internal data class DirectoryCache(
  val directory: RawDirectoryState,
  val folderSizes: Map<String, Long>,
  val hasLoadedFromDisk: Boolean,
  val badges: Map<DocumentId, FileBadge>,
  val dossierNames: Map<DocumentId, String>,
  val inFlightTrashIds: Set<DocumentId>,
  val inFlightTrashPaths: Set<String>,
  val inFlightTrashPrefixes: Set<String>,
  val inFlightMovedDirPaths: Set<String>,
  val sortOrder: FilesSortOrder,
  val folders: List<FileEntryItem>,
  val files: List<FileEntryItem>,
)

internal data class TypeFilesCache(
  val selectedType: FileTypeCategory?,
  val categoryDocs: List<DocumentMetadata>,
  val badges: Map<DocumentId, FileBadge>,
  val dossierNames: Map<DocumentId, String>,
  val sortOrder: FilesSortOrder,
  val items: List<FileEntryItem>,
)

private data class OverlaySets(
  val inFlightTrashIds: Set<DocumentId>,
  val inFlightTrashPaths: Set<String>,
  val inFlightTrashPrefixes: Set<String>,
  val inFlightRestoreIds: Set<DocumentId>,
)

/**
 * Pure, stage-memoized projector converting authoritative [FilesSourceState] into [FilesUiState]
 * slices. Every stage compares upstream references/sets and reuses its previous immutable output
 * when unchanged; cancellation mid-pass leaves the caller's previous [FilesProjectionCache] intact.
 */
internal object FilesStateProjector {
  private const val CANCELLATION_CHECK_INTERVAL = 256

  suspend fun project(
    sources: FilesSourceState,
    cache: FilesProjectionCache,
    fileResolver: (DocumentId) -> File,
  ): ProjectionOutput {
    coroutineContext.ensureActive()
    val overlay = buildOverlaySets(sources.mutations)
    val corpus = projectCorpus(sources, overlay, cache.corpus)
    coroutineContext.ensureActive()
    val semantics = projectSemantics(sources.semantic, sources.nowEpochMillis, cache.semantics)
    val trash = projectTrash(sources.mutations, overlay, sources.nowEpochMillis, cache.trash)
    val dossiers = projectDossiers(
      sources = sources,
      corpus = corpus,
      semantics = semantics,
      trash = trash,
      overlay = overlay,
      prev = cache.dossiers,
      fileResolver = fileResolver,
    )
    coroutineContext.ensureActive()
    val directory = projectDirectory(
      sources = sources,
      corpus = corpus,
      semantics = semantics,
      overlay = overlay,
      prev = cache.directory,
    )
    coroutineContext.ensureActive()
    val typeFiles = projectTypeFiles(
      selectedType = sources.selectedType,
      corpus = corpus,
      semantics = semantics,
      sortOrder = sources.sortOrder,
      prev = cache.typeFiles,
      fileResolver = fileResolver,
    )
    val nextCache = FilesProjectionCache(
      corpus = corpus,
      semantics = semantics,
      trash = trash,
      dossiers = dossiers,
      directory = directory,
      typeFiles = typeFiles,
    )
    val isLoadingTypeFiles = sources.selectedType != null &&
      typeFiles.items.isEmpty() &&
      !sources.scanned.hasLoadedFromDisk &&
      sources.scanned.isScanInFlight
    val result = FilesProjectionResult(
      directory = sources.directory.directory,
      isAtStorageRoot = sources.directory.isAtStorageRoot,
      breadcrumbs = sources.directory.breadcrumbs,
      storageSummary = sources.directory.storageSummary,
      isDirectoryLoaded = sources.directory.isLoaded,
      folders = directory.folders,
      files = directory.files,
      folderSizes = corpus.folderSizes,
      hasLoadedFromDisk = sources.scanned.hasLoadedFromDisk,
      typeSummaries = corpus.typeSummaries,
      selectedType = sources.selectedType,
      typeFiles = typeFiles.items,
      isLoadingTypeFiles = isLoadingTypeFiles,
      trashedItems = trash.merged,
      totalTrashBytes = trash.totalTrashBytes,
      dossiers = dossiers.cards,
      nowEpochMillis = sources.nowEpochMillis,
    )
    return ProjectionOutput(result = result, cache = nextCache)
  }

  private fun buildOverlaySets(mutations: MutationOverlayState): OverlaySets {
    if (mutations.pendingTrashOps.isEmpty() && mutations.pendingRestoreOps.isEmpty()) {
      return EMPTY_OVERLAY_SETS
    }
    val trashIds = HashSet<DocumentId>()
    val trashPaths = HashSet<String>()
    val trashPrefixes = HashSet<String>()
    for (op in mutations.pendingTrashOps.values) {
      trashIds.addAll(op.targetIds)
      trashPaths.addAll(op.targetPaths)
      trashPrefixes.addAll(op.dirPrefixes)
    }
    val restoreIds = HashSet<DocumentId>()
    for (op in mutations.pendingRestoreOps.values) {
      restoreIds.addAll(op.targetIds)
    }
    return OverlaySets(
      inFlightTrashIds = trashIds,
      inFlightTrashPaths = trashPaths,
      inFlightTrashPrefixes = trashPrefixes,
      inFlightRestoreIds = restoreIds,
    )
  }

  private suspend fun projectCorpus(
    sources: FilesSourceState,
    overlay: OverlaySets,
    prev: CorpusCache?,
  ): CorpusCache {
    val rawDocs = sources.scanned.rawDocs
    val movedScanPaths = sources.mutations.inFlightMovedScanPaths
    if (
      prev != null &&
      rawDocs === prev.rawDocs &&
      overlay.inFlightTrashIds == prev.inFlightTrashIds &&
      overlay.inFlightTrashPrefixes == prev.inFlightTrashPrefixes &&
      movedScanPaths == prev.inFlightMovedScanPaths
    ) {
      return prev
    }
    val hasFilters = overlay.inFlightTrashIds.isNotEmpty() ||
      overlay.inFlightTrashPrefixes.isNotEmpty() ||
      movedScanPaths.isNotEmpty()
    val visibleDocs = if (!hasFilters) {
      rawDocs
    } else {
      val filtered = ArrayList<DocumentMetadata>(rawDocs.size)
      for ((index, doc) in rawDocs.withIndex()) {
        if (index % CANCELLATION_CHECK_INTERVAL == 0) coroutineContext.ensureActive()
        val rel = doc.id.relativePath
        val hidden = doc.id in overlay.inFlightTrashIds ||
          rel in movedScanPaths ||
          overlay.inFlightTrashPrefixes.any { prefix -> rel.startsWith(prefix) }
        if (!hidden) filtered.add(doc)
      }
      filtered
    }
    val folderSizes = computeFolderSizes(visibleDocs)
    val docsByCategory = visibleDocs.groupBy { FileTypeCategory.resolve(it.displayName, it.type) }
    val typeSummaries = buildTypeSummaries(docsByCategory)
    val metadataById = visibleDocs.associateBy { it.id }
    return CorpusCache(
      rawDocs = rawDocs,
      inFlightTrashIds = overlay.inFlightTrashIds,
      inFlightTrashPrefixes = overlay.inFlightTrashPrefixes,
      inFlightMovedScanPaths = movedScanPaths,
      visibleDocs = visibleDocs,
      folderSizes = folderSizes,
      docsByCategory = docsByCategory,
      typeSummaries = typeSummaries,
      metadataById = metadataById,
    )
  }

  private fun projectSemantics(
    semantic: SemanticSourceState,
    nowEpochMillis: Long,
    prev: SemanticsCache?,
  ): SemanticsCache {
    val badges = if (
      prev != null &&
      semantic.insights === prev.insights &&
      (semantic.insights.isEmpty() || nowEpochMillis == prev.badgesNowEpochMillis)
    ) {
      prev.badges
    } else {
      buildBadgesMap(semantic.insights, nowEpochMillis)
    }
    val dossierNames = if (prev != null && semantic.dossiers === prev.dossiers) {
      prev.dossierNames
    } else {
      buildDossierNameMap(semantic.dossiers)
    }
    return SemanticsCache(
      insights = semantic.insights,
      badgesNowEpochMillis = nowEpochMillis,
      badges = badges,
      dossiers = semantic.dossiers,
      dossierNames = dossierNames,
    )
  }

  private fun projectTrash(
    mutations: MutationOverlayState,
    overlay: OverlaySets,
    nowEpochMillis: Long,
    prev: TrashCache?,
  ): TrashCache {
    if (
      prev != null &&
      mutations.diskTrashed === prev.diskTrashed &&
      mutations.pendingTrashOps == prev.pendingTrashOps &&
      mutations.pendingRestoreOps == prev.pendingRestoreOps &&
      (mutations.diskTrashed.isEmpty() || nowEpochMillis == prev.trashNowEpochMillis)
    ) {
      return prev
    }
    val diskItems = mutations.diskTrashed
      .filterNot { it.id in overlay.inFlightRestoreIds }
      .map { doc ->
        TrashedEntryItem(
          document = doc,
          documentType = if (doc.isDirectory) DocumentType.OTHER else DocumentTypeResolver.resolve(doc.displayName),
          daysRemaining = computeTrashDaysRemaining(doc.trashedAtEpochMillis, nowEpochMillis),
        )
      }
    val diskIds = diskItems.mapTo(HashSet()) { it.document.id }
    val pendingOptimistic = mutableListOf<TrashedEntryItem>()
    if (mutations.pendingTrashOps.isNotEmpty()) {
      val seenIds = HashSet<DocumentId>()
      for (op in mutations.pendingTrashOps.values.sortedByDescending { it.opId }) {
        for ((docId, entry) in op.optimisticEntries) {
          if (docId !in diskIds && docId !in overlay.inFlightRestoreIds && seenIds.add(docId)) {
            pendingOptimistic.add(entry)
          }
        }
      }
    }
    val merged = pendingOptimistic + diskItems
    val totalTrashBytes = merged.sumOf { it.document.sizeBytes }
    val trashedDocIds = merged.mapTo(HashSet()) { it.document.id }
    return TrashCache(
      diskTrashed = mutations.diskTrashed,
      pendingTrashOps = mutations.pendingTrashOps,
      pendingRestoreOps = mutations.pendingRestoreOps,
      trashNowEpochMillis = nowEpochMillis,
      merged = merged,
      totalTrashBytes = totalTrashBytes,
      trashedDocIds = trashedDocIds,
    )
  }

  private fun projectDossiers(
    sources: FilesSourceState,
    corpus: CorpusCache,
    semantics: SemanticsCache,
    trash: TrashCache,
    overlay: OverlaySets,
    prev: DossiersCache?,
    fileResolver: (DocumentId) -> File,
  ): DossiersCache {
    val hiddenIds = (overlay.inFlightTrashIds + trash.trashedDocIds + sources.mutations.purgedDocIds) -
      overlay.inFlightRestoreIds
    val hiddenPrefixes = overlay.inFlightTrashPrefixes + sources.mutations.purgedDirPrefixes
    if (
      prev != null &&
      corpus.metadataById === prev.metadataById &&
      sources.semantic.dossiers === prev.dossiers &&
      sources.semantic.insights === prev.insights &&
      semantics.badges === prev.badges &&
      semantics.dossierNames === prev.dossierNames &&
      hiddenIds == prev.hiddenIds &&
      hiddenPrefixes == prev.hiddenPrefixes &&
      overlay.inFlightRestoreIds == prev.inFlightRestoreIds &&
      (sources.semantic.dossiers.isEmpty() || sources.nowEpochMillis == prev.dossiersNowEpochMillis)
    ) {
      return prev
    }
    val deadlinesByDoc = sources.semantic.insights
      .filterIsInstance<Insight.Deadline>()
      .flatMap { dl -> dl.documentIds.map { it to dl } }
      .toMap()
    val cards = sources.semantic.dossiers
      .mapNotNull { dossier ->
        val visibleIds = dossier.documentIds.filterNot { docId ->
          docId !in overlay.inFlightRestoreIds && (
            docId in hiddenIds ||
              hiddenPrefixes.any { prefix -> docId.relativePath.startsWith(prefix) }
            )
        }
        if (visibleIds.isEmpty()) return@mapNotNull null
        val entries = visibleIds.map { docId ->
          corpus.metadataById[docId]?.toFileEntryItem(fileResolver, semantics.badges, semantics.dossierNames)
            ?: buildFallbackDossierItem(docId, fileResolver, semantics.badges, semantics.dossierNames)
        }
        val folders = entries.map { it.parentLabel }.filter { it.isNotBlank() }.distinct()
        val deadline = visibleIds.firstNotNullOfOrNull { docId ->
          deadlinesByDoc[docId]?.let { dl ->
            formatDeadlineBadge(dl.dueDateIso, sources.nowEpochMillis)?.let { badge ->
              DossierDeadlineUi(title = dl.title, dueDateIso = dl.dueDateIso, badgeLabel = badge)
            }
          }
        }
        DossierCardUiModel(
          id = dossier.id,
          name = dossier.name,
          isPinned = dossier.isPinned,
          fileCount = entries.size,
          folderCount = folders.size.coerceAtLeast(1),
          sourceLabels = folders,
          deadline = deadline,
          files = entries,
        )
      }
      .sortedWith(compareByDescending<DossierCardUiModel> { it.isPinned }.thenByDescending { it.fileCount })
    return DossiersCache(
      metadataById = corpus.metadataById,
      dossiers = sources.semantic.dossiers,
      insights = sources.semantic.insights,
      badges = semantics.badges,
      dossierNames = semantics.dossierNames,
      hiddenIds = hiddenIds,
      hiddenPrefixes = hiddenPrefixes,
      inFlightRestoreIds = overlay.inFlightRestoreIds,
      dossiersNowEpochMillis = sources.nowEpochMillis,
      cards = cards,
    )
  }

  private fun projectDirectory(
    sources: FilesSourceState,
    corpus: CorpusCache,
    semantics: SemanticsCache,
    overlay: OverlaySets,
    prev: DirectoryCache?,
  ): DirectoryCache {
    val dir = sources.directory
    val movedDirPaths = sources.mutations.inFlightMovedDirPaths
    val hasLoaded = sources.scanned.hasLoadedFromDisk
    if (
      prev != null &&
      dir === prev.directory &&
      corpus.folderSizes === prev.folderSizes &&
      hasLoaded == prev.hasLoadedFromDisk &&
      semantics.badges === prev.badges &&
      semantics.dossierNames === prev.dossierNames &&
      overlay.inFlightTrashIds == prev.inFlightTrashIds &&
      overlay.inFlightTrashPaths == prev.inFlightTrashPaths &&
      overlay.inFlightTrashPrefixes == prev.inFlightTrashPrefixes &&
      movedDirPaths == prev.inFlightMovedDirPaths &&
      sources.sortOrder == prev.sortOrder
    ) {
      return prev
    }
    val folders = sortEntries(
      dir.rawFolders
        .filterNot { item -> isHiddenDirectoryEntry(item, overlay, movedDirPaths) }
        .map { it.withFolderSize(corpus.folderSizes, hasLoaded) },
      sources.sortOrder,
    )
    val files = sortEntries(
      dir.rawFiles
        .filterNot { item -> isHiddenDirectoryEntry(item, overlay, movedDirPaths) }
        .map { it.withSemantics(semantics.badges, semantics.dossierNames) },
      sources.sortOrder,
    )
    return DirectoryCache(
      directory = dir,
      folderSizes = corpus.folderSizes,
      hasLoadedFromDisk = hasLoaded,
      badges = semantics.badges,
      dossierNames = semantics.dossierNames,
      inFlightTrashIds = overlay.inFlightTrashIds,
      inFlightTrashPaths = overlay.inFlightTrashPaths,
      inFlightTrashPrefixes = overlay.inFlightTrashPrefixes,
      inFlightMovedDirPaths = movedDirPaths,
      sortOrder = sources.sortOrder,
      folders = folders,
      files = files,
    )
  }

  private suspend fun projectTypeFiles(
    selectedType: FileTypeCategory?,
    corpus: CorpusCache,
    semantics: SemanticsCache,
    sortOrder: FilesSortOrder,
    prev: TypeFilesCache?,
    fileResolver: (DocumentId) -> File,
  ): TypeFilesCache {
    val categoryDocs = selectedType?.let { corpus.docsByCategory[it].orEmpty() }.orEmpty()
    if (
      prev != null &&
      selectedType == prev.selectedType &&
      categoryDocs === prev.categoryDocs &&
      semantics.badges === prev.badges &&
      semantics.dossierNames === prev.dossierNames &&
      sortOrder == prev.sortOrder
    ) {
      return prev
    }
    val items = if (selectedType == null) {
      emptyList()
    } else {
      val mapped = ArrayList<FileEntryItem>(categoryDocs.size)
      for ((index, doc) in categoryDocs.withIndex()) {
        if (index % CANCELLATION_CHECK_INTERVAL == 0) coroutineContext.ensureActive()
        mapped.add(doc.toFileEntryItem(fileResolver, semantics.badges, semantics.dossierNames))
      }
      sortEntries(mapped, sortOrder)
    }
    return TypeFilesCache(
      selectedType = selectedType,
      categoryDocs = categoryDocs,
      badges = semantics.badges,
      dossierNames = semantics.dossierNames,
      sortOrder = sortOrder,
      items = items,
    )
  }

  private fun isHiddenDirectoryEntry(
    item: FileEntryItem,
    overlay: OverlaySets,
    movedDirPaths: Set<String>,
  ): Boolean {
    val rel = item.relativePath
    return item.documentId in overlay.inFlightTrashIds ||
      rel in overlay.inFlightTrashPaths ||
      rel in movedDirPaths ||
      overlay.inFlightTrashPrefixes.any { prefix -> rel.startsWith(prefix) }
  }

  private fun buildTypeSummaries(
    docsByCategory: Map<FileTypeCategory, List<DocumentMetadata>>,
  ): List<BucketSummary<FileTypeCategory>> =
    docsByCategory.entries
      .map { (category, matches) ->
        BucketSummary(
          bucket = category,
          fileCount = matches.size,
          totalBytes = matches.sumOf { it.sizeBytes },
        )
      }
      .sortedWith(
        compareBy<BucketSummary<FileTypeCategory>> { it.bucket == FileTypeCategory.OTHER }
          .thenByDescending { it.fileCount }
          .thenByDescending { it.totalBytes }
          .thenBy { it.bucket.label },
      )

  private fun buildBadgesMap(insights: List<Insight>, nowEpochMillis: Long): Map<DocumentId, FileBadge> {
    val result = HashMap<DocumentId, FileBadge>()
    for (insight in insights) {
      when (insight) {
        is Insight.Deadline -> {
          val label = formatDeadlineBadge(insight.dueDateIso, nowEpochMillis) ?: continue
          for (docId in insight.documentIds) {
            result[docId] = FileBadge(label = label, kind = FileBadgeKind.DEADLINE)
          }
        }
        is Insight.Duplicate -> {
          for (member in insight.group.members) {
            if (member.id != insight.group.suggestedKeepId && member.id !in result) {
              result[member.id] = FileBadge(label = "Duplicate", kind = FileBadgeKind.DUPLICATE)
            }
          }
        }
        else -> Unit
      }
    }
    return result
  }

  private fun buildDossierNameMap(dossiers: List<Dossier>): Map<DocumentId, String> {
    val result = HashMap<DocumentId, String>()
    for (dossier in dossiers) {
      for (docId in dossier.documentIds) {
        if (docId !in result) {
          result[docId] = dossier.name
        }
      }
    }
    return result
  }

  private fun DocumentMetadata.toFileEntryItem(
    fileResolver: (DocumentId) -> File,
    badges: Map<DocumentId, FileBadge>,
    dossierNames: Map<DocumentId, String>,
  ): FileEntryItem {
    val resolvedFile = fileResolver(id)
    val parentLabel = resolveDisplayParentLabel(id.relativePath, sourceLabel)
    return FileEntryItem(
      file = resolvedFile,
      documentId = id,
      name = displayName,
      isDirectory = false,
      documentType = type,
      sizeBytes = sizeBytes,
      childCount = null,
      lastModifiedEpochMillis = lastModifiedEpochMillis,
      parentLabel = parentLabel,
      relativePath = id.relativePath,
      badge = badges[id],
      dossierName = dossierNames[id],
    )
  }

  private fun buildFallbackDossierItem(
    docId: DocumentId,
    fileResolver: (DocumentId) -> File,
    badges: Map<DocumentId, FileBadge>,
    dossierNames: Map<DocumentId, String>,
  ): FileEntryItem {
    val resolved = fileResolver(docId)
    val name = docId.relativePath.substringAfterLast('/')
    val docType = DocumentTypeResolver.resolve(name)
    val sourceLabel = DocumentMetadata(
      id = docId,
      displayName = name.ifBlank { "file" },
      type = docType,
      sizeBytes = 0L,
      lastModifiedEpochMillis = 0L,
    ).sourceLabel
    val parent = resolveDisplayParentLabel(docId.relativePath, sourceLabel)
    return FileEntryItem(
      file = resolved,
      documentId = docId,
      name = name,
      isDirectory = false,
      documentType = docType,
      sizeBytes = null,
      childCount = null,
      lastModifiedEpochMillis = 0L,
      parentLabel = parent,
      relativePath = docId.relativePath,
      badge = badges[docId],
      dossierName = dossierNames[docId],
    )
  }

  private fun FileEntryItem.withSemantics(
    badges: Map<DocumentId, FileBadge>,
    dossierNames: Map<DocumentId, String>,
  ): FileEntryItem {
    val nextBadge = documentId?.let { badges[it] }
    val nextDossier = documentId?.let { dossierNames[it] }
    return if (nextBadge == badge && nextDossier == dossierName) {
      this
    } else {
      copy(badge = nextBadge, dossierName = nextDossier)
    }
  }

  private fun sortEntries(items: List<FileEntryItem>, order: FilesSortOrder): List<FileEntryItem> =
    when (order) {
      FilesSortOrder.NAME -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
      FilesSortOrder.NEWEST -> items.sortedWith(
        compareByDescending<FileEntryItem> { it.lastModifiedEpochMillis }
          .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
      )
      FilesSortOrder.LARGEST -> items.sortedWith(
        compareByDescending<FileEntryItem> { it.sizeBytes != null }
          .thenByDescending { it.sizeBytes ?: Long.MIN_VALUE }
          .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
      )
    }

  private val EMPTY_OVERLAY_SETS = OverlaySets(
    inFlightTrashIds = emptySet(),
    inFlightTrashPaths = emptySet(),
    inFlightTrashPrefixes = emptySet(),
    inFlightRestoreIds = emptySet(),
  )
}

internal fun normalizeDossierFilter(
  currentFilter: DossierFilter,
  activeDossier: DossierCardUiModel?,
): DossierFilter {
  if (activeDossier == null) return DossierFilter.All
  if (currentFilter == DossierFilter.All) return currentFilter
  return if (currentFilter in availableDossierFilters(activeDossier.files)) currentFilter else DossierFilter.All
}

internal fun FileEntryItem.withFolderSize(
  folderSizes: Map<String, Long>,
  scannedLoaded: Boolean,
): FileEntryItem {
  if (!isDirectory) return this
  val resolvedSize = when {
    documentId == null || childCount == null || isExcludedDirectory(relativePath) -> null
    scannedLoaded -> folderSizes[relativePath] ?: 0L
    childCount == 0 -> 0L
    else -> null
  }
  return if (resolvedSize == sizeBytes) this else copy(sizeBytes = resolvedSize)
}

private fun isExcludedDirectory(relativePath: String): Boolean =
  FileStorageRepository.DEFAULT_EXCLUDED_RELATIVE_DIRS.any { excluded ->
    relativePath == excluded || relativePath.startsWith("$excluded/")
  }

internal fun resolveDisplayParentLabel(
  relativePath: String,
  sourceLabel: String,
): String {
  val normalized = relativePath.replace('\\', '/')
  val lower = normalized.lowercase(Locale.ROOT)
  if (lower.startsWith("android/media/") || lower.startsWith("whatsapp/") || "/whatsapp" in lower) {
    return if ("whatsapp" in lower) "WhatsApp" else sourceLabel
  }
  val leafParent = normalized.substringBeforeLast('/', missingDelimiterValue = "")
    .substringAfterLast('/')
  if (leafParent.isBlank()) return sourceLabel
  val lowerLeaf = leafParent.lowercase(Locale.ROOT)
  if (lowerLeaf == "sent" || lowerLeaf == "private") {
    return sourceLabel.ifBlank { leafParent }
  }
  return leafParent
}

internal fun computeFolderSizes(documents: List<DocumentMetadata>): Map<String, Long> {
  if (documents.isEmpty()) return emptyMap()
  val sizes = HashMap<String, Long>()
  for (doc in documents) {
    val bytes = doc.sizeBytes
    if (bytes <= 0L) continue
    val path = doc.id.relativePath
    var slashIndex = path.lastIndexOf('/')
    while (slashIndex > 0) {
      val dirPath = path.substring(0, slashIndex)
      sizes[dirPath] = (sizes[dirPath] ?: 0L) + bytes
      slashIndex = path.lastIndexOf('/', startIndex = slashIndex - 1)
    }
  }
  return sizes
}
