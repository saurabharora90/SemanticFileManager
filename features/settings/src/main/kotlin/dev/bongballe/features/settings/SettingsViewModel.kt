package dev.bongballe.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.llm.LlmEngine
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.base.qualifier.WithScope
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.LlmAvailability
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class SettingsViewModel internal constructor(
  private val userPreferencesRepository: UserPreferencesRepository,
  private val documentIndexer: DocumentIndexer,
  private val indexSyncTrigger: IndexSyncTrigger,
  private val llmEngine: LlmEngine,
  private val textEmbedder: TextEmbedder,
  private val fileStorage: FileStorageRepository,
  private val storageRootProvider: StorageRootProvider,
  private val ioDispatcher: CoroutineDispatcher,
  private val appScope: CoroutineScope,
  private val autoLoad: Boolean,
) : ViewModel() {

  @Inject
  constructor(
    userPreferencesRepository: UserPreferencesRepository,
    documentIndexer: DocumentIndexer,
    indexSyncTrigger: IndexSyncTrigger,
    llmEngine: LlmEngine,
    textEmbedder: TextEmbedder,
    fileStorage: FileStorageRepository,
    storageRootProvider: StorageRootProvider,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    userPreferencesRepository = userPreferencesRepository,
    documentIndexer = documentIndexer,
    indexSyncTrigger = indexSyncTrigger,
    llmEngine = llmEngine,
    textEmbedder = textEmbedder,
    fileStorage = fileStorage,
    storageRootProvider = storageRootProvider,
    ioDispatcher = ioDispatcher,
    appScope = appScope,
    autoLoad = true,
  )

  private val snackbarIds = AtomicLong(1L)
  private val _uiState = MutableStateFlow(SettingsUiState())
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  private var lastProgress: IndexProgress = IndexProgress.Idle

  init {
    if (autoLoad) {
      observeState()
      refreshStats()
      loadCapabilities()
    }
  }

  private fun observeState() {
    viewModelScope.launch {
      userPreferencesRepository.preferences
        .catch { error ->
          if (error is CancellationException) throw error
          logcat(LOG_TAG, LogPriority.WARN) { "Preferences stream failed: ${error.asLog()}" }
        }
        .collect { prefs ->
          _uiState.update { state ->
            state.copy(
              preferences = prefs,
              folderPicker = state.folderPicker?.let { picker ->
                val alreadyExcluded = picker.currentRelativeDir != null &&
                  picker.currentRelativeDir in prefs.excludedRelativeDirs
                picker.copy(
                  alreadyExcluded = alreadyExcluded,
                  canExcludeHere = picker.currentRelativeDir != null && !alreadyExcluded,
                )
              },
            )
          }
        }
    }

    viewModelScope.launch {
      documentIndexer.progress.collect { progress ->
        val finishedPass = progress is IndexProgress.Completed && lastProgress !is IndexProgress.Completed
        lastProgress = progress
        _uiState.update { it.copy(indexProgress = progress) }
        if (finishedPass) {
          refreshStats()
        }
      }
    }
  }

  @Suppress("TooGenericExceptionCaught")
  fun refreshStats() {
    viewModelScope.launch {
      try {
        val stats = documentIndexer.getStats()
        _uiState.update { it.copy(indexStats = stats, statsLoaded = true) }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: RuntimeException) {
        logcat(LOG_TAG, LogPriority.WARN) { "Failed to load index stats: ${e.asLog()}" }
      }
    }
  }

  @Suppress("TooGenericExceptionCaught")
  fun loadCapabilities() {
    viewModelScope.launch {
      val modelSummary = try {
        val availability = llmEngine.checkAvailability()
        formatLocalModelSummary(availability)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: RuntimeException) {
        logcat(LOG_TAG, LogPriority.WARN) { "LLM availability check failed: ${e.asLog()}" }
        formatLocalModelSummary(LlmAvailability.Error(e.message ?: "Unable to check model status"))
      }

      val embedderReady = try {
        textEmbedder.isAvailable()
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: RuntimeException) {
        logcat(LOG_TAG, LogPriority.WARN) { "Embedder availability check failed: ${e.asLog()}" }
        false
      }

      _uiState.update { it.copy(localModel = modelSummary, embedderAvailable = embedderReady) }
    }
  }

  fun setOcrEnabled(enabled: Boolean) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.setOcrEnabled(enabled)
        logcat(LOG_TAG, LogPriority.INFO) { "Settings updated ocrEnabled=$enabled" }
      }.await()
      if (enabled) {
        indexSyncTrigger.requestImmediateSync()
        showMessage("OCR enabled. Scanning images and scans.")
      } else {
        showMessage("OCR paused for future scans.")
      }
    }
  }

  fun setOvernightEnrichmentEnabled(enabled: Boolean) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.setOvernightEnrichmentEnabled(enabled)
        logcat(LOG_TAG, LogPriority.INFO) { "Settings updated overnightEnrichmentEnabled=$enabled" }
      }.await()
    }
  }

  fun setDeadlineRemindersEnabled(enabled: Boolean) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.setDeadlineRemindersEnabled(enabled)
        logcat(LOG_TAG, LogPriority.INFO) { "Settings updated deadlineRemindersEnabled=$enabled" }
      }.await()
    }
  }

  fun setDuplicateAlertsEnabled(enabled: Boolean) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.setDuplicateAlertsEnabled(enabled)
        logcat(LOG_TAG, LogPriority.INFO) { "Settings updated duplicateAlertsEnabled=$enabled" }
      }.await()
    }
  }

  fun setWeeklyStorageDigestEnabled(enabled: Boolean) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.setWeeklyStorageDigestEnabled(enabled)
        logcat(LOG_TAG, LogPriority.INFO) { "Settings updated weeklyStorageDigestEnabled=$enabled" }
      }.await()
    }
  }

  fun openLocalAiModelSheet() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.LocalAiModel) }
    loadCapabilities()
  }

  fun openIndexInspectorSheet() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.IndexInspector) }
    refreshStats()
  }

  fun openExcludedFoldersSheet() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.ExcludedFolders) }
  }

  fun openWipeIndexDialog() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.WipeIndexConfirm) }
  }

  fun dismissSheet() {
    _uiState.update { it.copy(activeSheet = null, folderPicker = null) }
  }

  fun openExcludeFolderPicker() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.ExcludeFolderPicker) }
    loadPickerDirectory(storageRootProvider.externalStorageRoot)
  }

  fun openFolderInPicker(directory: File) {
    loadPickerDirectory(directory)
  }

  fun navigatePickerUp() {
    val picker = _uiState.value.folderPicker ?: return
    if (picker.breadcrumbs.size <= 1) return
    val parent = picker.breadcrumbs[picker.breadcrumbs.lastIndex - 1].directory
    loadPickerDirectory(parent)
  }

  fun confirmExcludeCurrentFolder() {
    val relativeDir = _uiState.value.folderPicker?.currentRelativeDir ?: return
    _uiState.update { it.copy(activeSheet = SettingsSheet.ExcludedFolders, folderPicker = null) }
    addExcludedFolder(relativeDir)
  }

  fun addExcludedFolder(relativeDir: String) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.addExcludedDir(relativeDir)
        logcat(LOG_TAG, LogPriority.INFO) { "Excluded folder added: path=$relativeDir" }
      }.await()
      indexSyncTrigger.requestImmediateSync()
      showMessage("Excluded $relativeDir")
    }
  }

  fun removeExcludedFolder(relativeDir: String) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.removeExcludedDir(relativeDir)
        logcat(LOG_TAG, LogPriority.INFO) { "Excluded folder removed: path=$relativeDir" }
      }.await()
      indexSyncTrigger.requestImmediateSync()
      showMessage("Removed $relativeDir")
    }
  }

  fun scanAllFilesNow() {
    indexSyncTrigger.requestFullSync()
    logcat(LOG_TAG, LogPriority.INFO) { "Triggered full storage scan from Index inspector" }
    showMessage("Full scan queued")
  }

  fun confirmWipeIndex() {
    _uiState.update { it.copy(activeSheet = null) }
    viewModelScope.launch {
      appScope.async {
        documentIndexer.wipeIndex()
        logcat(LOG_TAG, LogPriority.INFO) { "AI index wiped by user" }
      }.await()
      refreshStats()
      showMessage("AI index wiped")
    }
  }

  fun dismissSnackbar() {
    _uiState.update { it.copy(snackbarMessage = null) }
  }

  private fun showMessage(text: String) {
    val id = snackbarIds.getAndIncrement()
    _uiState.update { it.copy(snackbarMessage = SettingsSnackbarMessage(id = id, text = text)) }
  }

  private fun loadPickerDirectory(directory: File) {
    viewModelScope.launch {
      val root = storageRootProvider.externalStorageRoot
      val state = withContext(ioDispatcher) {
        val canonicalRoot = safeCanonical(root)
        val canonicalDir = safeCanonical(directory)
        val safeDir = if (canonicalDir.path == canonicalRoot.path ||
          canonicalDir.path.startsWith(canonicalRoot.path + File.separator)
        ) {
          canonicalDir
        } else {
          canonicalRoot
        }
        val relativeDir = relativePathOrNull(canonicalRoot, safeDir)
        val subdirs = fileStorage.listDirectory(safeDir)
          .filter { entry -> entry.isDirectory && !isSystemExcludedDir(canonicalRoot, entry) }
          .sortedBy { it.name.lowercase() }
        val excluded = _uiState.value.preferences.excludedRelativeDirs
        val alreadyExcluded = relativeDir != null && relativeDir in excluded
        ExcludeFolderPickerState(
          currentDirectory = safeDir,
          breadcrumbs = buildBreadcrumbs(canonicalRoot, safeDir),
          subdirectories = subdirs,
          currentRelativeDir = relativeDir,
          canExcludeHere = relativeDir != null && !alreadyExcluded,
          alreadyExcluded = alreadyExcluded,
        )
      }
      _uiState.update { it.copy(folderPicker = state) }
    }
  }

  private fun buildBreadcrumbs(root: File, current: File): List<SettingsBreadcrumb> {
    val relative = relativePathOrNull(root, current) ?: return listOf(SettingsBreadcrumb(root, "Storage"))
    val result = mutableListOf(SettingsBreadcrumb(root, "Storage"))
    var cursor = root
    relative.split('/').forEach { segment ->
      cursor = File(cursor, segment)
      result.add(SettingsBreadcrumb(cursor, segment))
    }
    return result
  }

  private fun isSystemExcludedDir(root: File, entry: File): Boolean {
    if (entry.name.startsWith('.')) return true
    val rel = relativePathOrNull(root, entry) ?: return false
    return rel in FileStorageRepository.DEFAULT_EXCLUDED_RELATIVE_DIRS
  }

  private fun relativePathOrNull(root: File, target: File): String? {
    val canonicalRoot = safeCanonical(root)
    val canonicalTarget = safeCanonical(target)
    if (canonicalTarget.path == canonicalRoot.path) return null
    val prefix = canonicalRoot.path + File.separator
    if (!canonicalTarget.path.startsWith(prefix)) return null
    return canonicalTarget.path.removePrefix(prefix).replace(File.separatorChar, '/')
  }

  private fun safeCanonical(file: File): File = try {
    file.canonicalFile
  } catch (_: IOException) {
    file.absoluteFile
  }

  private companion object {
    const val LOG_TAG = "SettingsViewModel"
  }
}
