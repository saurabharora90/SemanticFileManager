package dev.bongballe.semanticfilemanager

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.crossfade
import dev.bongballe.features.files.FilePreviewKeyer
import dev.bongballe.semanticfilemanager.di.AppGraph
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import dev.zacsweers.metrox.android.MetroApplication

class SemanticFileManagerApp :
  Application(),
  MetroApplication,
  Configuration.Provider,
  SingletonImageLoader.Factory {

  internal val appGraph by lazy { createGraphFactory<AppGraph.Factory>().create(this) }

  override val appComponentProviders: MetroAppComponentProviders
    get() = appGraph

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder()
      .setWorkerFactory(appGraph.workerFactory)
      .build()

  override fun newImageLoader(context: Context): ImageLoader =
    ImageLoader.Builder(context)
      .components {
        add(FilePreviewKeyer())
        add(appGraph.fileThumbnailFetcherFactory)
      }
      .crossfade(true)
      .build()

  override fun onCreate() {
    super.onCreate()
    appGraph.appLifecycleMonitor.install()
    appGraph.logcatInitializer.install()
    appGraph.bugReportHost.installOnAppStartup()
    appGraph.logcatInitializer.logAppStarted()
  }
}
