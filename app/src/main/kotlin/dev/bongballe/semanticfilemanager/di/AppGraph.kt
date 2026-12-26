package dev.bongballe.semanticfilemanager.di

import android.app.Application
import android.content.Context
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.index.CleanupRepository
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.index.InsightRepository
import dev.bongballe.data.index.SearchRepository
import dev.bongballe.data.llm.OnDeviceLlmService
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.extract.DocumentExtractor
import dev.bongballe.libs.redact.PiiEntityDetector
import dev.bongballe.libs.redact.ShareCleanFlattener
import dev.bongballe.semanticfilemanager.work.SemanticFileManagerWorkerFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

@DependencyGraph(AppScope::class)
interface AppGraph :
  MetroAppComponentProviders,
  ViewModelGraph {

  val workerFactory: SemanticFileManagerWorkerFactory
  val documentExtractor: DocumentExtractor
  val piiEntityDetector: PiiEntityDetector
  val shareCleanFlattener: ShareCleanFlattener
  val fileStorageRepository: FileStorageRepository
  val textEmbedder: TextEmbedder
  val documentIndexer: DocumentIndexer
  val searchRepository: SearchRepository
  val insightRepository: InsightRepository
  val cleanupRepository: CleanupRepository
  val dossierRepository: DossierRepository
  val onDeviceLlmService: OnDeviceLlmService

  @Provides
  fun provideApplicationContext(application: Application): Context = application

  @Provides
  @WithScope(AppScope::class)
  fun providesApplicationCoroutineScope(
    @WithDispatcherType(DispatcherType.MAIN) dispatcher: CoroutineDispatcher,
  ): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)

  @DependencyGraph.Factory
  fun interface Factory {
    fun create(@Provides application: Application): AppGraph
  }
}
