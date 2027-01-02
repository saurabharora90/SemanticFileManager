package dev.bongballe.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bongballe.data.embedding.EmbedderStatus
import dev.bongballe.data.embedding.EmbeddingQuotaExceededException
import dev.bongballe.data.embedding.TextEmbedder
import dev.bongballe.data.files.FileStorageRepository
import dev.bongballe.data.files.StorageRootProvider
import dev.bongballe.data.index.DocumentIndexer
import dev.bongballe.data.index.IndexSyncTrigger
import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.AppConfig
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

@ContributesIntoMap(AppScope::class)
@ViewModelKey
class SettingsViewModel internal constructor(
  private val userPreferencesRepository: UserPreferencesRepository,
  private val documentIndexer: DocumentIndexer,
  private val indexSyncTrigger: IndexSyncTrigger,
  private val documentAskRepository: DocumentAskRepository,
  private val textEmbedder: TextEmbedder,
  private val fileStorage: FileStorageRepository,
  private val storageRootProvider: StorageRootProvider,
  private val appConfig: AppConfig,
  private val ioDispatcher: CoroutineDispatcher,
  private val appScope: CoroutineScope,
  private val autoLoad: Boolean,
) : ViewModel() {

  @Inject
  constructor(
    userPreferencesRepository: UserPreferencesRepository,
    documentIndexer: DocumentIndexer,
    indexSyncTrigger: IndexSyncTrigger,
    documentAskRepository: DocumentAskRepository,
    textEmbedder: TextEmbedder,
    fileStorage: FileStorageRepository,
    storageRootProvider: StorageRootProvider,
    appConfig: AppConfig,
    @WithDispatcherType(DispatcherType.IO) ioDispatcher: CoroutineDispatcher,
    @WithScope(AppScope::class) appScope: CoroutineScope,
  ) : this(
    userPreferencesRepository = userPreferencesRepository,
    documentIndexer = documentIndexer,
    indexSyncTrigger = indexSyncTrigger,
    documentAskRepository = documentAskRepository,
    textEmbedder = textEmbedder,
    fileStorage = fileStorage,
    storageRootProvider = storageRootProvider,
    appConfig = appConfig,
    ioDispatcher = ioDispatcher,
    appScope = appScope,
    autoLoad = true,
  )

  private val snackbarIds = AtomicLong(1L)
  private val _uiState = MutableStateFlow(
    SettingsUiState(debugVersionLabel = formatDebugVersionLabel(appConfig)),
  )
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  private var lastProgress: IndexProgress = IndexProgress.Idle
  private var pickerLoadJob: Job? = null
  private var localModelLoadJob: Job? = null
  private var prepareLocalModelJob: Job? = null
  private var embedderStatusLoadJob: Job? = null

  init {
    if (autoLoad) {
      observeState()
      refreshStats()
      loadCapabilities()
    }
  }

  private fun observeState() {
    viewModelScope.launch {
      userPreferencesRepository.preferences.collect { prefs ->
        _uiState.update { state ->
          state.copy(
            preferences = prefs,
            folderPicker = state.folderPicker?.let { picker ->
              val alreadyExcluded = picker.currentRelativeDir != null &&
                isExcludedOrCoveredByAncestor(picker.currentRelativeDir, prefs.excludedRelativeDirs)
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
        val finishedPass = progress is IndexProgress.Completed && progress != lastProgress
        lastProgress = progress
        _uiState.update { it.copy(indexProgress = progress) }
        if (finishedPass) {
          refreshStats()
        }
      }
    }
  }

  fun refreshStats() {
    viewModelScope.launch {
      val stats = documentIndexer.getStats()
      _uiState.update { it.copy(indexStats = stats, statsLoaded = true) }
    }
  }

  fun loadCapabilities() {
    if (prepareLocalModelJob?.isActive != true) {
      localModelLoadJob?.cancel()
      localModelLoadJob = viewModelScope.launch {
        val availability = documentAskRepository.checkAvailability()
        if (prepareLocalModelJob?.isActive != true && !_uiState.value.isPreparingLocalModel) {
          _uiState.update { it.copy(localModel = formatLocalModelSummary(availability)) }
        }
      }
    }
    refreshEmbedderStatus()
  }

  fun prepareLocalModel() {
    if (_uiState.value.isPreparingLocalModel || prepareLocalModelJob?.isActive == true) return
    localModelLoadJob?.cancel()
    _uiState.update {
      it.copy(
        isPreparingLocalModel = true,
        localModel = formatLocalModelSummary(LlmAvailability.Downloading),
      )
    }
    prepareLocalModelJob = viewModelScope.launch {
      var updated = false
      val availability = try {
        val resolved = appScope.async {
          documentAskRepository.prepareModel()
        }.await()
        _uiState.update {
          it.copy(
            isPreparingLocalModel = false,
            localModel = formatLocalModelSummary(resolved),
          )
        }
        updated = true
        resolved
      } finally {
        if (!updated) {
          _uiState.update { it.copy(isPreparingLocalModel = false) }
        }
      }
      when (availability) {
        is LlmAvailability.Ready -> showMessage("Gemini Nano is ready")
        is LlmAvailability.Unavailable,
        is LlmAvailability.Error,
        -> showMessage("Could not activate Gemini Nano")
        LlmAvailability.Downloadable,
        LlmAvailability.Downloading,
        -> Unit
      }
    }
  }

  private fun refreshEmbedderStatus() {
    embedderStatusLoadJob?.cancel()
    embedderStatusLoadJob = viewModelScope.launch {
      val status = try {
        textEmbedder.checkStatus()
      } catch (_: EmbeddingQuotaExceededException) {
        EmbedderStatus.QuotaExceeded
      }
      _uiState.update { it.copy(embedderStatus = status) }
    }
  }

  fun setOcrEnabled(enabled: Boolean) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.setOcrEnabled(enabled)
        logcat(LOG_TAG, LogPriority.INFO) { "Settings updated ocrEnabled=$enabled" }
        if (enabled) {
          indexSyncTrigger.requestImmediateSync()
        }
      }.await()
      if (enabled) {
        showMessage("OCR enabled. Scanning images and scans.")
      } else {
        showMessage("OCR paused for future scans.")
      }
    }
  }

  fun setSmartDossierLabelsEnabled(enabled: Boolean) {
    appScope.launch {
      userPreferencesRepository.setSmartDossierLabelsEnabled(enabled)
      logcat(LOG_TAG, LogPriority.INFO) { "Settings updated smartDossierLabelsEnabled=$enabled" }
    }
  }

  fun setDeadlineRemindersEnabled(enabled: Boolean) {
    appScope.launch {
      userPreferencesRepository.setDeadlineRemindersEnabled(enabled)
      logcat(LOG_TAG, LogPriority.INFO) { "Settings updated deadlineRemindersEnabled=$enabled" }
    }
  }

  fun setDuplicateAlertsEnabled(enabled: Boolean) {
    appScope.launch {
      userPreferencesRepository.setDuplicateAlertsEnabled(enabled)
      logcat(LOG_TAG, LogPriority.INFO) { "Settings updated duplicateAlertsEnabled=$enabled" }
    }
  }

  fun setWeeklyStorageDigestEnabled(enabled: Boolean) {
    appScope.launch {
      userPreferencesRepository.setWeeklyStorageDigestEnabled(enabled)
      logcat(LOG_TAG, LogPriority.INFO) { "Settings updated weeklyStorageDigestEnabled=$enabled" }
    }
  }

  fun openLocalAiModelSheet() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.LocalAiModel) }
    loadCapabilities()
  }

  fun openIndexInspectorSheet() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.IndexInspector) }
    refreshStats()
    refreshEmbedderStatus()
  }

  fun openExcludedFoldersSheet() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.ExcludedFolders) }
  }

  fun openWipeIndexDialog() {
    _uiState.update { it.copy(activeSheet = SettingsSheet.WipeIndexConfirm) }
  }

  fun dismissSheet() {
    pickerLoadJob?.cancel()
    pickerLoadJob = null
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
    val picker = _uiState.value.folderPicker ?: return
    val relativeDir = picker.currentRelativeDir ?: return
    if (!picker.canExcludeHere) return
    pickerLoadJob?.cancel()
    pickerLoadJob = null
    _uiState.update { it.copy(activeSheet = SettingsSheet.ExcludedFolders, folderPicker = null) }
    addExcludedFolder(relativeDir)
  }

  fun addExcludedFolder(relativeDir: String) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.addExcludedDir(relativeDir)
        logcat(LOG_TAG, LogPriority.INFO) { "Excluded folder added: path=$relativeDir" }
        indexSyncTrigger.requestImmediateSync()
      }.await()
      showMessage("Excluded $relativeDir")
    }
  }

  fun removeExcludedFolder(relativeDir: String) {
    viewModelScope.launch {
      appScope.async {
        userPreferencesRepository.removeExcludedDir(relativeDir)
        logcat(LOG_TAG, LogPriority.INFO) { "Excluded folder removed: path=$relativeDir" }
        indexSyncTrigger.requestImmediateSync()
      }.await()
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
    pickerLoadJob?.cancel()
    pickerLoadJob = viewModelScope.launch {
      val root = storageRootProvider.externalStorageRoot
      val loaded = withContext(ioDispatcher) {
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
        LoadedPickerDirectory(
          safeDir = safeDir,
          breadcrumbs = buildBreadcrumbs(canonicalRoot, safeDir),
          subdirectories = subdirs,
          relativeDir = relativeDir,
        )
      }
      _uiState.update { current ->
        if (current.activeSheet != SettingsSheet.ExcludeFolderPicker) {
          current
        } else {
          val alreadyExcluded = loaded.relativeDir != null &&
            isExcludedOrCoveredByAncestor(loaded.relativeDir, current.preferences.excludedRelativeDirs)
          current.copy(
            folderPicker = ExcludeFolderPickerState(
              currentDirectory = loaded.safeDir,
              breadcrumbs = loaded.breadcrumbs,
              subdirectories = loaded.subdirectories,
              currentRelativeDir = loaded.relativeDir,
              canExcludeHere = loaded.relativeDir != null && !alreadyExcluded,
              alreadyExcluded = alreadyExcluded,
            ),
          )
        }
      }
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

  private data class LoadedPickerDirectory(
    val safeDir: File,
    val breadcrumbs: List<SettingsBreadcrumb>,
    val subdirectories: List<File>,
    val relativeDir: String?,
  )

  internal companion object {
    const val LOG_TAG = "SettingsViewModel"

    fun isExcludedOrCoveredByAncestor(relativeDir: String, excludedDirs: Set<String>): Boolean =
      excludedDirs.any { excluded ->
        relativeDir == excluded || relativeDir.startsWith("$excluded/")
      }
  }
}
