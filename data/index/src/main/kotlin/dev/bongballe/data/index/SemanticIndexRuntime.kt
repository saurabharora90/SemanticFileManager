package dev.bongballe.data.index

import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * Self-contained bundle of real `:data:index` repositories backed by a dedicated [FileIndexStore]
 * directory. Useful for eval harnesses, device model spikes, and integration tests without needing
 * a DI graph.
 */
class SemanticIndexRuntime(
  val indexer: DocumentIndexer,
  val searchRepository: SearchRepository,
  val cleanupRepository: CleanupRepository,
  val insightRepository: InsightRepository,
  val dossierRepository: DossierRepository,
) {
  companion object {
    fun create(
      indexDirectory: File,
      fileStorage: FileStorageRepository,
      extractor: DocumentExtractor,
      embedder: TextEmbedder,
      ioContext: CoroutineContext,
      defaultContext: CoroutineContext = ioContext,
    ): SemanticIndexRuntime {
      val store = FileIndexStore(
        directoryProvider = object : IndexDirectoryProvider {
          override val indexDirectory: File = indexDirectory
        },
      )
      val deadlineExtractor = DeadlineExtractor()
      val duplicateDetector = DuplicateDetector()
      val dossierClusterer = DossierClusterer()

      return SemanticIndexRuntime(
        indexer = DefaultDocumentIndexer(
          fileStorage = fileStorage,
          extractor = extractor,
          chunker = TextChunker(),
          embedder = embedder,
          store = store,
          deadlineExtractor = deadlineExtractor,
          duplicateDetector = duplicateDetector,
          dossierClusterer = dossierClusterer,
          ioContext = ioContext,
        ),
        searchRepository = DefaultSearchRepository(store, embedder, defaultContext),
        cleanupRepository = DefaultCleanupRepository(store, duplicateDetector, defaultContext),
        insightRepository = DefaultInsightRepository(store, ioContext),
        dossierRepository = DefaultDossierRepository(store, ioContext),
      )
    }
  }
}
