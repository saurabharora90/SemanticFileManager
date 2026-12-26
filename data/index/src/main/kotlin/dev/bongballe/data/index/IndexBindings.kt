package dev.bongballe.data.index

import android.content.Context
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.extract.TextChunker
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

@ContributesTo(AppScope::class)
@BindingContainer
object IndexBindings {

  private val storesByDir = ConcurrentHashMap<File, FileIndexStore>()

  private fun storeFor(context: Context): IndexStore {
    val provider = AndroidIndexDirectoryProvider(context)
    val key = provider.indexDirectory.canonicalFile
    return storesByDir.computeIfAbsent(key) { FileIndexStore(provider) }
  }

  @Provides
  @SingleIn(AppScope::class)
  fun provideDocumentIndexer(
    context: Context,
    fileStorage: FileStorageRepository,
    extractor: DocumentExtractor,
    embedder: TextEmbedder,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ): DocumentIndexer =
    DefaultDocumentIndexer(
      fileStorage = fileStorage,
      extractor = extractor,
      chunker = TextChunker(),
      embedder = embedder,
      store = storeFor(context),
      deadlineExtractor = DeadlineExtractor(),
      duplicateDetector = DuplicateDetector(),
      dossierClusterer = EmbeddingDossierClusterer(),
      ioContext = ioContext,
    )

  @Provides
  @SingleIn(AppScope::class)
  fun provideSearchRepository(
    context: Context,
    embedder: TextEmbedder,
    @WithDispatcherType(DispatcherType.DEFAULT) defaultContext: CoroutineContext,
  ): SearchRepository =
    DefaultSearchRepository(
      store = storeFor(context),
      embedder = embedder,
      defaultContext = defaultContext,
    )

  @Provides
  @SingleIn(AppScope::class)
  fun provideCleanupRepository(
    context: Context,
    @WithDispatcherType(DispatcherType.DEFAULT) defaultContext: CoroutineContext,
  ): CleanupRepository =
    DefaultCleanupRepository(
      store = storeFor(context),
      duplicateDetector = DuplicateDetector(),
      defaultContext = defaultContext,
    )

  @Provides
  @SingleIn(AppScope::class)
  fun provideInsightRepository(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ): InsightRepository =
    DefaultInsightRepository(
      store = storeFor(context),
      ioContext = ioContext,
    )

  @Provides
  @SingleIn(AppScope::class)
  fun provideDossierRepository(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ): DossierRepository =
    DefaultDossierRepository(
      store = storeFor(context),
      ioContext = ioContext,
    )
}
