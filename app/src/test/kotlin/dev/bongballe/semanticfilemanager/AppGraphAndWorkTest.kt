package dev.bongballe.semanticfilemanager

import android.app.Application
import android.provider.MediaStore
import androidx.work.testing.TestListenableWorkerBuilder
import com.google.common.truth.Truth.assertThat
import dev.bongballe.semanticfilemanager.di.AppGraph
import dev.bongballe.semanticfilemanager.work.IndexWorkScheduler
import dev.bongballe.semanticfilemanager.work.IndexWorker
import dev.zacsweers.metro.createGraphFactory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppGraphAndWorkTest {

  @Test
  fun appGraph_resolvesAllHeadlessDataAndLibraryBindings() {
    val app: Application = RuntimeEnvironment.getApplication()
    val graph = createGraphFactory<AppGraph.Factory>().create(app)

    assertThat(graph.workerFactory).isNotNull()
    assertThat(graph.documentExtractor).isNotNull()
    assertThat(graph.piiEntityDetector).isNotNull()
    assertThat(graph.shareCleanFlattener).isNotNull()
    assertThat(graph.fileStorageRepository).isNotNull()
    assertThat(graph.textEmbedder).isNotNull()
    assertThat(graph.documentIndexer).isNotNull()
    assertThat(graph.searchRepository).isNotNull()
    assertThat(graph.insightRepository).isNotNull()
    assertThat(graph.cleanupRepository).isNotNull()
    assertThat(graph.dossierRepository).isNotNull()
    assertThat(graph.onDeviceLlmService).isNotNull()
  }

  @Test
  fun workerFactory_createsIndexWorkerWithInjectedDependencies() {
    val app: Application = RuntimeEnvironment.getApplication()
    val graph = createGraphFactory<AppGraph.Factory>().create(app)

    val worker = TestListenableWorkerBuilder<IndexWorker>(app)
      .setWorkerFactory(graph.workerFactory)
      .build()

    assertThat(worker).isInstanceOf(IndexWorker::class.java)
  }

  @Test
  fun indexWorkScheduler_configuresExpectedConstraints() {
    val overnight = IndexWorkScheduler.overnightMaintenanceConstraints()
    assertThat(overnight.requiresCharging()).isTrue()
    assertThat(overnight.requiresBatteryNotLow()).isTrue()

    val observer = IndexWorkScheduler.mediaStoreObserverConstraints()
    val expectedUri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    assertThat(observer.contentUriTriggers.map { it.uri }).contains(expectedUri)
  }
}
