package dev.bongballe.features.settings

import dev.bongballe.data.embedding.EmbedderStatus
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.UserPreferences
import java.io.File

enum class LocalModelStatusTone {
  Checking,
  Ready,
  Unavailable,
  Error,
}

data class LocalModelSummary(
  val headline: String,
  val detail: String,
  val tone: LocalModelStatusTone,
  val availability: LlmAvailability? = null,
)

data class SettingsBreadcrumb(val directory: File, val label: String)

data class ExcludeFolderPickerState(
  val currentDirectory: File,
  val breadcrumbs: List<SettingsBreadcrumb>,
  val subdirectories: List<File>,
  val currentRelativeDir: String?,
  val canExcludeHere: Boolean,
  val alreadyExcluded: Boolean,
)

sealed interface SettingsSheet {
  data object LocalAiModel : SettingsSheet
  data object IndexInspector : SettingsSheet
  data object ExcludedFolders : SettingsSheet
  data object ExcludeFolderPicker : SettingsSheet
  data object WipeIndexConfirm : SettingsSheet
}

data class SettingsSnackbarMessage(val id: Long, val text: String)

data class SettingsUiState(
  val preferences: UserPreferences = UserPreferences(),
  val indexProgress: IndexProgress = IndexProgress.Idle,
  val indexStats: IndexStats = IndexStats(),
  val statsLoaded: Boolean = false,
  val localModel: LocalModelSummary = LocalModelSummary(
    headline = "Checking on-device model...",
    detail = "Inspecting local model availability on this device.",
    tone = LocalModelStatusTone.Checking,
  ),
  val embedderStatus: EmbedderStatus? = null,
  val isPreparingLocalModel: Boolean = false,
  val activeSheet: SettingsSheet? = null,
  val folderPicker: ExcludeFolderPickerState? = null,
  val snackbarMessage: SettingsSnackbarMessage? = null,
  val debugVersionLabel: String? = null,
)
