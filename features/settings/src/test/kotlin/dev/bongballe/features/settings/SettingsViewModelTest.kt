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
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.ImageFingerprint
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.model.AskAnswer
import dev.bongballe.libs.model.DocumentComparison
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentMetadata
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.IndexSyncMode
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.TrashedDocument
import dev.bongballe.libs.model.UserPreferences
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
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
  fun formatLocalModelSummary_formatsAllGeminiNanoStatesWithoutNpuOrFilePaths() {
    val ready = formatLocalModelSummary(LlmAvailability.Ready(modelName = "Gemini Nano"))
    assertThat(ready.headline).isEqualTo("Gemini Nano · Ready")
    assertThat(ready.headline).doesNotContain("NPU")
    assertThat(ready.detail).doesNotContain("NPU")
    assertThat(ready.detail).contains("Android AICore")

    val downloadable = formatLocalModelSummary(LlmAvailability.Downloadable)
    assertThat(downloadable.headline).isEqualTo("Gemini Nano ready to set up")
    assertThat(downloadable.tone).isEqualTo(LocalModelStatusTone.Unavailable)

    val downloading = formatLocalModelSummary(LlmAvailability.Downloading)
    assertThat(downloading.headline).isEqualTo("Preparing Gemini Nano...")
    assertThat(downloading.tone).isEqualTo(LocalModelStatusTone.Checking)

    val unavailable = formatLocalModelSummary(LlmAvailability.Unavailable("Not supported"))
    assertThat(unavailable.headline).isEqualTo("Not supported on this device")
    assertThat(unavailable.detail).isEqualTo("Not supported")

    val error = formatLocalModelSummary(LlmAvailability.Error("Quota hit"))
    assertThat(error.headline).isEqualTo("Status unavailable")
    assertThat(error.tone).isEqualTo(LocalModelStatusTone.Error)
  }

  @Test
  fun prepareLocalModel_transitionsDownloadingToReadyAndShowsSnackbar() = runTest(testDispatcher) {
    val prepareGate = CompletableDeferred<LlmAvailability>()
    val askRepo = FakeDocumentAskRepository(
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
    assertThat(vm.uiState.value.snackbarMessage?.text).isEqualTo("Gemini Nano is ready")
  }

  @Test
  fun togglesAndFolderExclusions_triggerExpectedSyncs() = runTest(testDispatcher) {
    val prefs = FakeUserPreferencesRepository(UserPreferences(ocrEnabled = false))
    val syncTrigger = RecordingIndexSyncTrigger()
    val indexer = FakeDocumentIndexer(stats = SettingsTestFixtures.sampleStats)
    val vm = createViewModel(prefs = prefs, indexer = indexer, syncTrigger = syncTrigger)

    advanceUntilIdle()
    assertThat(vm.uiState.value.statsLoaded).isTrue()
    assertThat(vm.uiState.value.indexStats.totalDocumentCount).isEqualTo(1_482)
    assertThat(vm.uiState.value.localModel.headline).isEqualTo("Gemini Nano · Ready")
    assertThat(vm.uiState.value.embedderStatus)
      .isEqualTo(EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256)))

    vm.setOcrEnabled(true)
    advanceUntilIdle()
    assertThat(prefs.state.value.ocrEnabled).isTrue()
    assertThat(syncTrigger.immediateSyncCount).isEqualTo(1)

    vm.setOcrEnabled(false)
    advanceUntilIdle()
    assertThat(prefs.state.value.ocrEnabled).isFalse()
    assertThat(syncTrigger.immediateSyncCount).isEqualTo(1)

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
    assertThat(syncTrigger.immediateSyncCount).isEqualTo(2)

    vm.removeExcludedFolder("DCIM/Private")
    advanceUntilIdle()
    assertThat(prefs.state.value.excludedRelativeDirs).isEmpty()
    assertThat(syncTrigger.immediateSyncCount).isEqualTo(3)

    vm.scanAllFilesNow()
    assertThat(syncTrigger.fullSyncCount).isEqualTo(1)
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

    val prefs = FakeUserPreferencesRepository(UserPreferences(excludedRelativeDirs = setOf("DCIM/Work")))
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
      fileStorage = FakeFileStorageRepository(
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
    val indexer = FakeDocumentIndexer(stats = IndexStats(totalDocumentCount = 10))
    val vm = createViewModel(indexer = indexer)
    advanceUntilIdle()
    assertThat(indexer.getStatsCalls).isEqualTo(1)

    indexer.emitProgress(IndexProgress.Completed(indexedCount = 1, skippedCount = 9, removedCount = 0))
    advanceUntilIdle()
    assertThat(indexer.getStatsCalls).isEqualTo(2)

    // Conflated transition directly from Completed -> Completed still refreshes stats.
    indexer.emitProgress(IndexProgress.Completed(indexedCount = 2, skippedCount = 9, removedCount = 0))
    advanceUntilIdle()
    assertThat(indexer.getStatsCalls).isEqualTo(3)
  }

  @Test
  fun addExcludedFolder_survivesViewModelStoreClearAndTriggersSync() {
    runBlocking {
      val gate = CompletableDeferred<Unit>()
      val started = CompletableDeferred<Unit>()
      val prefs = FakeUserPreferencesRepository(
        writeStarted = started,
        writeGate = gate,
      )
      val syncTrigger = RecordingIndexSyncTrigger()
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
      assertThat(syncTrigger.immediateSyncCount).isEqualTo(1)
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
  fun confirmWipeIndex_survivesViewModelStoreClear() {
    runBlocking {
      val gate = CompletableDeferred<Unit>()
      val started = CompletableDeferred<Unit>()
      val indexer = FakeDocumentIndexer(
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

      assertThat(indexer.wipeCount).isEqualTo(1)
    }
  }

  @Test
  fun debugBuild_exposesFormattedDebugVersionLabelInUiState() {
    val vm = createViewModel(
      appConfig = FakeAppConfig(isDebug = true, versionName = "0.2.3", versionCode = 7),
    )

    assertThat(vm.uiState.value.debugVersionLabel).isEqualTo("Version 0.2.3 (7) · debug")
  }

  @Test
  fun releaseBuild_omitsDebugVersionLabelInUiState() {
    val vm = createViewModel(
      appConfig = FakeAppConfig(isDebug = false, versionName = "0.2.3", versionCode = 7),
    )

    assertThat(vm.uiState.value.debugVersionLabel).isNull()
  }

  private val testScheduler
    get() = testDispatcher.scheduler

  private fun createViewModel(
    prefs: FakeUserPreferencesRepository = FakeUserPreferencesRepository(),
    indexer: FakeDocumentIndexer = FakeDocumentIndexer(),
    syncTrigger: RecordingIndexSyncTrigger = RecordingIndexSyncTrigger(),
    askRepo: FakeDocumentAskRepository = FakeDocumentAskRepository(),
    fileStorage: FakeFileStorageRepository = FakeFileStorageRepository(),
    textEmbedder: FakeTextEmbedder = FakeTextEmbedder(),
    appConfig: AppConfig = FakeAppConfig(),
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

  private data class FakeAppConfig(
    override val isDebug: Boolean = true,
    override val applicationId: String = "dev.bongballe.semanticfilemanager.dev",
    override val buildType: String = if (isDebug) "debug" else "release",
    override val versionName: String = "0.1.0",
    override val versionCode: Int = 1,
  ) : AppConfig

  private class FakeUserPreferencesRepository(
    initial: UserPreferences = UserPreferences(),
    private val writeStarted: CompletableDeferred<Unit>? = null,
    private val writeGate: CompletableDeferred<Unit>? = null,
  ) : UserPreferencesRepository {
    val state = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = state

    override suspend fun getPreferences(): UserPreferences = state.value

    override suspend fun addExcludedDir(relativeDir: String) {
      writeStarted?.complete(Unit)
      writeGate?.await()
      state.update { it.copy(excludedRelativeDirs = it.excludedRelativeDirs + relativeDir) }
    }

    override suspend fun removeExcludedDir(relativeDir: String) {
      state.update { it.copy(excludedRelativeDirs = it.excludedRelativeDirs - relativeDir) }
    }

    override suspend fun setOcrEnabled(enabled: Boolean) {
      state.update { it.copy(ocrEnabled = enabled) }
    }

    override suspend fun setSmartDossierLabelsEnabled(enabled: Boolean) {
      state.update { it.copy(smartDossierLabelsEnabled = enabled) }
    }

    override suspend fun setDeadlineRemindersEnabled(enabled: Boolean) {
      state.update { it.copy(deadlineRemindersEnabled = enabled) }
    }

    override suspend fun setDuplicateAlertsEnabled(enabled: Boolean) {
      state.update { it.copy(duplicateAlertsEnabled = enabled) }
    }

    override suspend fun setWeeklyStorageDigestEnabled(enabled: Boolean) {
      state.update { it.copy(weeklyStorageDigestEnabled = enabled) }
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
      state.update { it.copy(onboardingCompleted = completed) }
    }

    override suspend fun setLastStorageDigestNotifiedEpochMillis(epochMillis: Long) {
      state.update { it.copy(lastStorageDigestNotifiedEpochMillis = epochMillis) }
    }
  }

  private class FakeDocumentIndexer(
    private val stats: IndexStats = IndexStats(),
    private val wipeStarted: CompletableDeferred<Unit>? = null,
    private val wipeGate: CompletableDeferred<Unit>? = null,
  ) : DocumentIndexer {
    var wipeCount = 0
    var getStatsCalls = 0
    private val _progress = MutableStateFlow<IndexProgress>(IndexProgress.Idle)
    override val progress: StateFlow<IndexProgress> = _progress

    fun emitProgress(next: IndexProgress) {
      _progress.value = next
    }

    override suspend fun sync(
      excludedRelativeDirs: Set<String>,
      nowEpochMillis: Long,
      syncMode: IndexSyncMode,
      ocrEnabled: Boolean,
      preferencesProvider: (suspend () -> UserPreferences)?,
      clockMillis: (() -> Long)?,
      onProgress: (IndexProgress) -> Unit,
    ): IndexProgress.Completed = IndexProgress.Completed(0, 0, 0)

    override suspend fun getStats(): IndexStats {
      getStatsCalls++
      return stats
    }

    override suspend fun wipeIndex() {
      wipeStarted?.complete(Unit)
      wipeGate?.await()
      wipeCount++
    }
  }

  private class RecordingIndexSyncTrigger : IndexSyncTrigger {
    var immediateSyncCount = 0
    var fullSyncCount = 0

    override fun requestImmediateSync() {
      immediateSyncCount++
    }

    override fun requestFullSync() {
      fullSyncCount++
    }
  }

  private class FakeDocumentAskRepository(
    private val availability: LlmAvailability = LlmAvailability.Ready(modelName = "Gemini Nano"),
    private val onPrepare: suspend () -> LlmAvailability = { availability },
  ) : DocumentAskRepository {
    override suspend fun checkAvailability(): LlmAvailability = availability

    override suspend fun prepareModel(): LlmAvailability = onPrepare()

    override suspend fun ask(
      question: String,
      dossierId: String?,
      maxContextChunks: Int,
    ): AskAnswer = error("Unused in test")

    override suspend fun compareVersions(previousId: DocumentId, latestId: DocumentId): DocumentComparison =
      error("Unused in test")

    override suspend fun suggestDossierLabel(documentTitles: List<String>, excerpts: List<String>): String? = null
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

    override suspend fun isAvailable(): Boolean = true

    override suspend fun embed(text: String, task: EmbeddingTask, title: String?): FloatArray = FloatArray(0)
  }

  private class FakeFileStorageRepository(private val onListDirectory: (suspend () -> Unit)? = null) :
    FileStorageRepository {
    override suspend fun scanDocuments(excludedRelativeDirs: Set<String>): List<DocumentMetadata> = emptyList()
    override fun resolveFile(id: DocumentId): File = error("Unused in test")
    override suspend fun computeSha256(id: DocumentId): String = error("Unused in test")
    override suspend fun computeImageFingerprint(id: DocumentId): ImageFingerprint? = null
    override suspend fun listDirectory(directory: File): List<File> {
      onListDirectory?.invoke()
      return directory.listFiles()?.toList().orEmpty()
    }
    override suspend fun renameFile(file: File, newName: String): File? = null
    override suspend fun moveFile(file: File, targetDirectory: File): File? = null
    override suspend fun copyFile(file: File, targetDirectory: File): File? = null
    override suspend fun trashDocument(id: DocumentId, nowEpochMillis: Long): TrashedDocument =
      error("Unused in test")
    override suspend fun restoreDocument(id: DocumentId): Boolean = false
    override suspend fun listTrashedDocuments(): List<TrashedDocument> = emptyList()
    override suspend fun purgeExpiredTrash(nowEpochMillis: Long, retentionMillis: Long): Int = 0
  }
}
