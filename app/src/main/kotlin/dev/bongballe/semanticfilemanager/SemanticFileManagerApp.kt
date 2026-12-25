package dev.bongballe.semanticfilemanager

import android.app.Application
import dev.bongballe.semanticfilemanager.di.AppGraph
import dev.zacsweers.metro.createGraph
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import dev.zacsweers.metrox.android.MetroApplication

class SemanticFileManagerApp :
  Application(),
  MetroApplication {

  private val appGraph by lazy { createGraph<AppGraph>() }

  override val appComponentProviders: MetroAppComponentProviders
    get() = appGraph
}
