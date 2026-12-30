package dev.bongballe.semanticfilemanager.di

import android.app.Application
import android.content.Context
import dev.bongballe.features.files.FileThumbnailFetcher
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.semanticfilemanager.AndroidAppLifecycleMonitor
import dev.bongballe.semanticfilemanager.LogcatInitializer
import dev.bongballe.semanticfilemanager.bugreport.BugReportHost
import dev.bongballe.semanticfilemanager.notifications.InsightDismissHandler
import dev.bongballe.semanticfilemanager.work.SemanticFileManagerWorkerFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

@DependencyGraph(AppScope::class)
interface AppGraph :
  MetroAppComponentProviders,
  ViewModelGraph {

  val appLifecycleMonitor: AndroidAppLifecycleMonitor
  val logcatInitializer: LogcatInitializer
  val bugReportHost: BugReportHost
  val insightDismissHandler: InsightDismissHandler
  val workerFactory: SemanticFileManagerWorkerFactory
  val fileThumbnailFetcherFactory: FileThumbnailFetcher.Factory

  @WithDispatcherType(DispatcherType.IO)
  fun ioDispatcher(): CoroutineDispatcher

  @Provides
  fun provideApplicationContext(application: Application): Context = application

  @SingleIn(AppScope::class)
  @Provides
  @WithScope(AppScope::class)
  fun providesApplicationCoroutineScope(
    @WithDispatcherType(DispatcherType.MAIN_IMMEDIATE) dispatcher: CoroutineDispatcher,
  ): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)

  @DependencyGraph.Factory
  fun interface Factory {
    fun create(@Provides application: Application): AppGraph
  }
}
