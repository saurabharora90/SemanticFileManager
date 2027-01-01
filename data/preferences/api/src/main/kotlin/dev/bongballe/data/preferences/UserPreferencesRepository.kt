package dev.bongballe.data.preferences

import dev.bongballe.libs.model.UserPreferences
import kotlinx.coroutines.flow.Flow

/**
 * Persistence boundary for user settings across indexing, on-device intelligence, and proactive
 * notification categories.
 */
interface UserPreferencesRepository {
  val preferences: Flow<UserPreferences>

  suspend fun getPreferences(): UserPreferences
  suspend fun addExcludedDir(relativeDir: String)
  suspend fun removeExcludedDir(relativeDir: String)
  suspend fun setOcrEnabled(enabled: Boolean)
  suspend fun setSmartDossierLabelsEnabled(enabled: Boolean)
  suspend fun setDeadlineRemindersEnabled(enabled: Boolean)
  suspend fun setDuplicateAlertsEnabled(enabled: Boolean)
  suspend fun setWeeklyStorageDigestEnabled(enabled: Boolean)
  suspend fun setOnboardingCompleted(completed: Boolean)
  suspend fun setLastStorageDigestNotifiedEpochMillis(epochMillis: Long)
  suspend fun setHasCompletedFirstSearch(completed: Boolean)
  suspend fun setSearchNudgeDismissed(dismissed: Boolean)
}
