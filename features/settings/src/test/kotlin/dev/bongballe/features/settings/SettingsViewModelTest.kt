package dev.bongballe.features.settings

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.common.truth.Truth.assertThat
import dev.bongballe.data.embedding.EmbedderDescriptor
import dev.bongballe.data.embedding.EmbedderResolution
import dev.bongballe.data.embedding.EmbedderStatus
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.embedding.EmbeddingTask
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.UserPreferences
import dev.bongballe.libs.testing.fakes.FakeAppConfig
import dev.bongballe.libs.testing.fakes.FakeDocumentAskRepository
import dev.bongballe.libs.testing.fakes.FakeDocumentIndexer
import dev.bongballe.libs.testing.fakes.FakeFileStorageRepository
import dev.bongballe.libs.testing.fakes.FakeIndexSyncTrigger
import dev.bongballe.libs.testing.fakes.FakeUserPreferencesRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var tempRoot: File
  private lateinit var appScope: CoroutineScope

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    tempRoot = Files.createTempDirectory("sfm_settings_vm").toFile()
    appScope = CoroutineScope(SupervisorJob() + testDispatcher)
  }

  @After
  fun tearDown() {
    appScope.cancel()
    Dispatchers.resetMain()
    tempRoot.deleteRecursively()
  }

  @Test
  fun prepareLocalModel_transitionsDownloadingToReadyAndShowsSnackbar() = runTest(testDispatcher) {
    val prepareGate = CompletableDeferred<LlmAvailability>()
    val askRepo = TestDocumentAskRepository(
      availability = LlmAvailability.Downloadable,
      onPrepare = { prepareGate.await() },
    )
    val vm = createViewModel(askRepo = askRepo)
    advanceUntilIdle()
    assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Downloadable)

    vm.prepareLocalModel()
    assertThat(vm.uiState.value.isPreparingLocalModel).isTrue()
    assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Downloading)

    prepareGate.complete(LlmAvailability.Ready("Gemini Nano"))
    advanceUntilIdle()
    assertThat(vm.uiState.value.isPreparingLocalModel).isFalse()
    assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Ready("Gemini Nano"))
    assertThat(vm.uiState.value.snackbarMessage).isNotNull()
  }

  @Test
  fun togglesAndFolderExclusions_triggerExpectedSyncs() = runTest(testDispatcher) {
    val prefs = TestUserPreferencesRepository(UserPreferences(ocrEnabled = false))
    val syncTrigger = FakeIndexSyncTrigger()
    val indexer = TestDocumentIndexer(stats = SettingsTestFixtures.sampleStats)
    val vm = createViewModel(prefs = prefs, indexer = indexer, syncTrigger = syncTrigger)

    advanceUntilIdle()
    assertThat(vm.uiState.value.statsLoaded).isTrue()
    assertThat(vm.uiState.value.indexStats.totalDocumentCount).isEqualTo(1_482)
    assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Ready("Gemini Nano"))
    assertThat(vm.uiState.value.embedderStatus)
      .isEqualTo(EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256)))

    vm.setOcrEnabled(true)
    advanceUntilIdle()
    assertThat(prefs.state.value.ocrEnabled).isTrue()
    assertThat(syncTrigger.immediateSyncRequests).isEqualTo(1)

    vm.setOcrEnabled(false)
    advanceUntilIdle()
    assertThat(prefs.state.value.ocrEnabled).isFalse()
    assertThat(syncTrigger.immediateSyncRequests).isEqualTo(1)

    vm.setSmartDossierLabelsEnabled(false)
    vm.setDeadlineRemindersEnabled(false)
    vm.setDuplicateAlertsEnabled(false)
    vm.setWeeklyStorageDigestEnabled(false)
    advanceUntilIdle()
    assertThat(prefs.state.value.smartDossierLabelsEnabled).isFalse()
    assertThat(prefs.state.value.deadlineRemindersEnabled).isFalse()
    assertThat(prefs.state.value.duplicateAlertsEnabled).isFalse()
    assertThat(prefs.state.value.weeklyStorageDigestEnabled).isFalse()

    vm.addExcludedFolder("DCIM/Private")
    advanceUntilIdle()
    assertThat(prefs.state.value.excludedRelativeDirs).containsExactly("DCIM/Private")
    assertThat(syncTrigger.immediateSyncRequests).isEqualTo(2)

    vm.removeExcludedFolder("DCIM/Private")
    advanceUntilIdle()
    assertThat(prefs.state.value.excludedRelativeDirs).isEmpty()
    assertThat(syncTrigger.immediateSyncRequests).isEqualTo(3)

    vm.scanAllFilesNow()
    assertThat(syncTrigger.fullSyncRequests).isEqualTo(1)
  }

  @Test
  fun folderPicker_filtersSystemDirsAndBlocksAncestorCoveredExclusions() = runTest(testDispatcher) {
    val androidDir = File(tempRoot, "Android").apply { mkdirs() }
    File(androidDir, "data").mkdirs()
    File(androidDir, "obb").mkdirs()
    File(androidDir, "media").mkdirs()
    File(tempRoot, ".semantic_file_manager_trash").mkdirs()
    File(tempRoot, ".hidden").mkdirs()
    val dcim = File(tempRoot, "DCIM").apply { mkdirs() }
    val work = File(dcim, "Work").apply { mkdirs() }
    val workInvoices = File(work, "Invoices").apply { mkdirs() }
    File(tempRoot, "Documents").apply { mkdirs() }

    val prefs = TestUserPreferencesRepository(UserPreferences(excludedRelativeDirs = setOf("DCIM/Work")))
    val vm = createViewModel(prefs = prefs)
    advanceUntilIdle()

    vm.openExcludeFolderPicker()
    advanceUntilIdle()
    val rootPicker = checkNotNull(vm.uiState.value.folderPicker)
    assertThat(rootPicker.canExcludeHere).isFalse()
    assertThat(rootPicker.subdirectories.map { it.name }).containsExactly("Android", "DCIM", "Documents")

    vm.openFolderInPicker(androidDir)
    advanceUntilIdle()
    val androidPicker = checkNotNull(vm.uiState.value.folderPicker)
    assertThat(androidPicker.subdirectories.map { it.name }).containsExactly("media")

    vm.openFolderInPicker(dcim)
    advanceUntilIdle()
    val dcimPicker = checkNotNull(vm.uiState.value.folderPicker)
    assertThat(dcimPicker.currentRelativeDir).isEqualTo("DCIM")
    assertThat(dcimPicker.canExcludeHere).isTrue()
    assertThat(dcimPicker.alreadyExcluded).isFalse()

    vm.openFolderInPicker(work)
    advanceUntilIdle()
    val workPicker = checkNotNull(vm.uiState.value.folderPicker)
    assertThat(workPicker.currentRelativeDir).isEqualTo("DCIM/Work")
    assertThat(workPicker.canExcludeHere).isFalse()
    assertThat(workPicker.alreadyExcluded).isTrue()

    // Child directory under an excluded ancestor cannot be added redundantly.
    vm.openFolderInPicker(workInvoices)
    advanceUntilIdle()
    val childPicker = checkNotNull(vm.uiState.value.folderPicker)
    assertThat(childPicker.currentRelativeDir).isEqualTo("DCIM/Work/Invoices")
    assertThat(childPicker.canExcludeHere).isFalse()
    assertThat(childPicker.alreadyExcluded).isTrue()
    vm.confirmExcludeCurrentFolder()
    advanceUntilIdle()
    assertThat(prefs.state.value.excludedRelativeDirs).containsExactly("DCIM/Work")

    vm.navigatePickerUp()
    advanceUntilIdle()
    vm.navigatePickerUp()
    advanceUntilIdle()
    vm.confirmExcludeCurrentFolder()
    advanceUntilIdle()
    assertThat(prefs.state.value.excludedRelativeDirs).containsExactly("DCIM", "DCIM/Work")
  }

  @Test
  fun dismissSheet_cancelsInFlightPickerLoad() = runTest(testDispatcher) {
    val listGate = CompletableDeferred<Unit>()
    val listStarted = CompletableDeferred<Unit>()
    val vm = createViewModel(
      fileStorage = TestFileStorageRepository(
        onListDirectory = {
          listStarted.complete(Unit)
          listGate.await()
        },
      ),
    )
    advanceUntilIdle()

    vm.openExcludeFolderPicker()
    testScheduler.runCurrent()
    assertThat(listStarted.isCompleted).isTrue()

    vm.dismissSheet()
    listGate.complete(Unit)
    advanceUntilIdle()

    assertThat(vm.uiState.value.activeSheet).isNull()
    assertThat(vm.uiState.value.folderPicker).isNull()
  }

  @Test
  fun progressTransition_completedToCompletedRefreshesStats() = runTest(testDispatcher) {
    val indexer = TestDocumentIndexer(stats = IndexStats(totalDocumentCount = 10))
    val vm = createViewModel(indexer = indexer)
    advanceUntilIdle()
    assertThat(indexer.getStatsCalls).isEqualTo(1)

    indexer.mutableProgress.value = IndexProgress.Completed(indexedCount = 1, skippedCount = 9, removedCount = 0)
    advanceUntilIdle()
    assertThat(indexer.getStatsCalls).isEqualTo(2)

    // Conflated transition directly from Completed -> Completed still refreshes stats.
    indexer.mutableProgress.value = IndexProgress.Completed(indexedCount = 2, skippedCount = 9, removedCount = 0)
    advanceUntilIdle()
    assertThat(indexer.getStatsCalls).isEqualTo(3)
  }

  @Test
  fun addExcludedFolder_survivesViewModelStoreClearAndTriggersSync() {
    runBlocking {
      val gate = CompletableDeferred<Unit>()
      val started = CompletableDeferred<Unit>()
      val prefs = TestUserPreferencesRepository(
        writeStarted = started,
        writeGate = gate,
      )
      val syncTrigger = FakeIndexSyncTrigger()
      val store = ViewModelStore()
      val factory = viewModelFactory {
        initializer { createViewModel(prefs = prefs, syncTrigger = syncTrigger) }
      }
      val vm = ViewModelProvider(store, factory)[SettingsViewModel::class.java]
      testScheduler.advanceUntilIdle()

      vm.addExcludedFolder("Documents/Private")
      testScheduler.runCurrent()
      assertThat(started.isCompleted).isTrue()

      store.clear()
      gate.complete(Unit)
      testScheduler.advanceUntilIdle()

      assertThat(prefs.state.value.excludedRelativeDirs).containsExactly("Documents/Private")
      assertThat(syncTrigger.immediateSyncRequests).isEqualTo(1)
    }
  }

  @Test
  fun loadCapabilities_updatesLocalModelIndependentlyWhenEmbedderProbeSuspends() = runTest(testDispatcher) {
    val probeStarted = CompletableDeferred<Unit>()
    val probeGate = CompletableDeferred<Unit>()
    val embedder = FakeTextEmbedder(
      onCheckStatus = {
        probeStarted.complete(Unit)
        probeGate.await()
        EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256))
      },
    )
    val vm = createViewModel(textEmbedder = embedder)
    testScheduler.runCurrent()

    assertThat(probeStarted.isCompleted).isTrue()
    assertThat(vm.uiState.value.localModel.tone).isEqualTo(LocalModelStatusTone.Ready)
    assertThat(vm.uiState.value.embedderStatus).isNull()

    probeGate.complete(Unit)
    advanceUntilIdle()

    assertThat(vm.uiState.value.embedderStatus)
      .isEqualTo(EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256)))
    assertThat(embedder.resolveDescriptorCalls).isEqualTo(0)
  }

  @Test
  fun loadCapabilities_handlesQuotaExceededWithoutCrashing() = runTest(testDispatcher) {
    val embedder = FakeTextEmbedder(
      onCheckStatus = {
        throw EmbeddingQuotaExceededException("Quota exceeded", retryDelayMillis = 60_000L)
      },
    )
    val vm = createViewModel(textEmbedder = embedder)
    advanceUntilIdle()

    assertThat(vm.uiState.value.embedderStatus).isEqualTo(EmbedderStatus.QuotaExceeded)
    assertThat(embedder.resolveDescriptorCalls).isEqualTo(0)
  }

  @Test
  fun openLocalAiModelSheet_duringPrepareLocalModel_preservesPreparationAndResetsFlagOnCompletionOrFailure() =
    runTest(testDispatcher) {
      val prepareGate = CompletableDeferred<LlmAvailability>()
      val askRepo = TestDocumentAskRepository(
        availability = LlmAvailability.Downloadable,
        onPrepare = { prepareGate.await() },
      )
      val vm = createViewModel(askRepo = askRepo)
      advanceUntilIdle()

      vm.prepareLocalModel()
      testScheduler.runCurrent()
      assertThat(vm.uiState.value.isPreparingLocalModel).isTrue()
      assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Downloading)

      vm.openLocalAiModelSheet()
      testScheduler.runCurrent()
      assertThat(vm.uiState.value.activeSheet).isEqualTo(SettingsSheet.LocalAiModel)
      assertThat(vm.uiState.value.isPreparingLocalModel).isTrue()
      assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Downloading)

      prepareGate.complete(LlmAvailability.Ready("Gemini Nano"))
      advanceUntilIdle()
      assertThat(vm.uiState.value.isPreparingLocalModel).isFalse()
      assertThat(vm.uiState.value.localModel.availability).isEqualTo(LlmAvailability.Ready("Gemini Nano"))

      // Failure also clears isPreparingLocalModel via finally.
      val failingGate = CompletableDeferred<LlmAvailability>()
      val failingAskRepo = TestDocumentAskRepository(
        availability = LlmAvailability.Downloadable,
        onPrepare = { failingGate.await() },
      )
      val failingVm = createViewModel(askRepo = failingAskRepo)
      advanceUntilIdle()
      failingVm.prepareLocalModel()
      testScheduler.runCurrent()
      assertThat(failingVm.uiState.value.isPreparingLocalModel).isTrue()

      failingGate.cancel()
      advanceUntilIdle()
      assertThat(failingVm.uiState.value.isPreparingLocalModel).isFalse()
    }

  @Test
  fun confirmWipeIndex_survivesViewModelStoreClear() {
    runBlocking {
      val gate = CompletableDeferred<Unit>()
      val started = CompletableDeferred<Unit>()
      val indexer = TestDocumentIndexer(
        wipeStarted = started,
        wipeGate = gate,
      )
      val store = ViewModelStore()
      val factory = viewModelFactory {
        initializer { createViewModel(indexer = indexer) }
      }
      val vm = ViewModelProvider(store, factory)[SettingsViewModel::class.java]
      testScheduler.advanceUntilIdle()

      vm.confirmWipeIndex()
      testScheduler.runCurrent()
      assertThat(started.isCompleted).isTrue()

      store.clear()
      gate.complete(Unit)
      testScheduler.advanceUntilIdle()

      assertThat(indexer.wipeCalls).isEqualTo(1)
    }
  }

  @Test
  fun debugVersionLabel_exposedOnlyWhenDebugToolsEnabled() {
    val debugVm = createViewModel(
      appConfig = FakeAppConfig(isDebug = true, buildType = "debug", versionName = "0.2.3", versionCode = 7),
    )
    val internalVm = createViewModel(
      appConfig = FakeAppConfig(
        isDebug = false,
        isDebugToolsEnabled = true,
        buildType = "internal",
        versionName = "0.2.3",
        versionCode = 7,
      ),
    )
    val releaseVm = createViewModel(
      appConfig = FakeAppConfig(isDebug = false, buildType = "release", versionName = "0.2.3", versionCode = 7),
    )

    val debugLabel = debugVm.uiState.value.debugVersionLabel
    assertThat(debugLabel).isEqualTo("Version 0.2.3 (7) · debug")
    val internalLabel = internalVm.uiState.value.debugVersionLabel
    assertThat(internalLabel).isEqualTo("Version 0.2.3 (7) · internal")
    assertThat(releaseVm.uiState.value.debugVersionLabel).isNull()
  }

  private val testScheduler
    get() = testDispatcher.scheduler

  private fun createViewModel(
    prefs: TestUserPreferencesRepository = TestUserPreferencesRepository(),
    indexer: TestDocumentIndexer = TestDocumentIndexer(),
    syncTrigger: FakeIndexSyncTrigger = FakeIndexSyncTrigger(),
    askRepo: TestDocumentAskRepository = TestDocumentAskRepository(),
    fileStorage: TestFileStorageRepository = TestFileStorageRepository(),
    textEmbedder: FakeTextEmbedder = FakeTextEmbedder(),
    appConfig: AppConfig = FakeAppConfig(
      applicationId = "dev.bongballe.semanticfilemanager.dev",
      versionName = "0.1.0",
    ),
  ): SettingsViewModel = SettingsViewModel(
    userPreferencesRepository = prefs,
    documentIndexer = indexer,
    indexSyncTrigger = syncTrigger,
    documentAskRepository = askRepo,
    textEmbedder = textEmbedder,
    fileStorage = fileStorage,
    storageRootProvider = object : StorageRootProvider {
      override val externalStorageRoot: File get() = tempRoot
      override val trashDirectory: File get() = File(tempRoot, ".semantic_file_manager_trash")
    },
    appConfig = appConfig,
    ioDispatcher = testDispatcher,
    appScope = appScope,
    autoLoad = true,
  )

  private class TestUserPreferencesRepository(
    initial: UserPreferences = UserPreferences(),
    private val writeStarted: CompletableDeferred<Unit>? = null,
    private val writeGate: CompletableDeferred<Unit>? = null,
  ) : FakeUserPreferencesRepository(initial) {
    override suspend fun addExcludedDir(relativeDir: String) {
      writeStarted?.complete(Unit)
      writeGate?.await()
      super.addExcludedDir(relativeDir)
    }
  }

  private class TestDocumentIndexer(
    stats: IndexStats = IndexStats(),
    private val wipeStarted: CompletableDeferred<Unit>? = null,
    private val wipeGate: CompletableDeferred<Unit>? = null,
  ) : FakeDocumentIndexer(stats = stats) {
    var getStatsCalls = 0

    override suspend fun getStats(): IndexStats {
      getStatsCalls++
      return super.getStats()
    }

    override suspend fun wipeIndex() {
      wipeStarted?.complete(Unit)
      wipeGate?.await()
      super.wipeIndex()
    }
  }

  private class TestDocumentAskRepository(
    availability: LlmAvailability = LlmAvailability.Ready(modelName = "Gemini Nano"),
    private val onPrepare: suspend () -> LlmAvailability = { availability },
  ) : FakeDocumentAskRepository(availability = availability) {
    override suspend fun prepareModel(): LlmAvailability = onPrepare()
  }

  private class FakeTextEmbedder(
    private val onCheckStatus: suspend () -> EmbedderStatus = {
      EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256))
    },
  ) : TextEmbedder {
    var resolveDescriptorCalls = 0

    override suspend fun resolveDescriptor(allowDownload: Boolean): EmbedderResolution {
      resolveDescriptorCalls++
      return EmbedderResolution.Ready(EmbedderDescriptor("embedding-gemma-256d", 256))
    }

    override suspend fun checkStatus(): EmbedderStatus = onCheckStatus()

    override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray = FloatArray(0)
  }

  private class TestFileStorageRepository(private val onListDirectory: (suspend () -> Unit)? = null) :
    FakeFileStorageRepository() {
    override suspend fun listDirectory(directory: File): List<File> {
      onListDirectory?.invoke()
      return directory.listFiles()?.toList().orEmpty()
    }
  }
}
