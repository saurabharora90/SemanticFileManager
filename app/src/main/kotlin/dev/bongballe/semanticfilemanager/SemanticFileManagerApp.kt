package dev.bongballe.semanticfilemanager

import android.app.Application
import androidx.work.Configuration
import dev.bongballe.semanticfilemanager.di.AppGraph
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import dev.zacsweers.metrox.android.MetroApplication

class SemanticFileManagerApp :
  Application(),
  MetroApplication,
  Configuration.Provider {

  internal val appGraph by lazy { createGraphFactory<AppGraph.Factory>().create(this) }

  override val appComponentProviders: MetroAppComponentProviders
    get() = appGraph

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder()
      .setWorkerFactory(appGraph.workerFactory)
      .build()

  override fun onCreate() {
    super.onCreate()
    appGraph.appLifecycleMonitor.install()
    appGraph.logcatInitializer.install()
    appGraph.bugReportHost.installOnAppStartup()
    appGraph.logcatInitializer.logAppStarted()
  }
}
