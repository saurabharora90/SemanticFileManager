package dev.bongballe.semanticfilemanager

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.crossfade
import dev.bongballe.libs.design.FilePreviewKeyer
import dev.bongballe.libs.design.FileThumbnailFetcher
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

  override fun newImageLoader(context: Context): ImageLoader {
    val ioDispatcher = appGraph.ioDispatcher()
    return ImageLoader.Builder(context)
      .fetcherCoroutineContext(ioDispatcher)
      .decoderCoroutineContext(ioDispatcher)
      .memoryCache {
        MemoryCache.Builder()
          .maxSizePercent(context, MEMORY_CACHE_PERCENT)
          .build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(context.cacheDir.resolve(THUMBNAIL_DISK_CACHE_DIR))
          .maxSizeBytes(THUMBNAIL_DISK_CACHE_MAX_BYTES)
          .cleanupCoroutineContext(ioDispatcher)
          .build()
      }
      .components {
        add(FilePreviewKeyer())
        add(FileThumbnailFetcher.Factory(ioDispatcher, diskWriteScope = appGraph.appScope()))
      }
      .crossfade(true)
      .build()
  }

  override fun onCreate() {
    super.onCreate()
    appGraph.appLifecycleMonitor.install()
    appGraph.logcatInitializer.install()
    appGraph.bugReportHost.installOnAppStartup()
    appGraph.logcatInitializer.logAppStarted()
  }

  private companion object {
    const val MEMORY_CACHE_PERCENT = 0.25
    const val THUMBNAIL_DISK_CACHE_DIR = "thumbnail_disk_cache"
    const val THUMBNAIL_DISK_CACHE_MAX_BYTES = 100L * 1024L * 1024L
  }
}
