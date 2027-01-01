package dev.bongballe.data.testing.fakes

import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

open class FakeUserPreferencesRepository(initial: UserPreferences = UserPreferences()) : UserPreferencesRepository {
  val state = MutableStateFlow(initial)
  override val preferences: Flow<UserPreferences> = state

  override suspend fun getPreferences(): UserPreferences = state.value

  override suspend fun addExcludedDir(relativeDir: String) {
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

  override suspend fun setHasCompletedFirstSearch(completed: Boolean) {
    state.update { it.copy(hasCompletedFirstSearch = completed) }
  }

  override suspend fun setSearchNudgeDismissed(dismissed: Boolean) {
    state.update { it.copy(searchNudgeDismissed = dismissed) }
  }
}
