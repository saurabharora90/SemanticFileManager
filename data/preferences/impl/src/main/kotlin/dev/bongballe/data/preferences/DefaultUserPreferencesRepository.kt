package dev.bongballe.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.UserPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultUserPreferencesRepository
internal constructor(
  private val dataStore: DataStore<Preferences>,
  private val ioContext: CoroutineContext,
) : UserPreferencesRepository {

  @Inject
  constructor(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    dataStore = PreferenceDataStoreFactory.create(
      scope = CoroutineScope(SupervisorJob() + ioContext),
      produceFile = { context.applicationContext.preferencesDataStoreFile(STORE_FILE_NAME) },
    ),
    ioContext = ioContext,
  )

  override val preferences: Flow<UserPreferences> =
    dataStore.data.map { prefs -> prefs.toUserPreferences() }

  override suspend fun getPreferences(): UserPreferences =
    withContext(ioContext) {
      preferences.first()
    }

  override suspend fun addExcludedDir(relativeDir: String) {
    val normalized = normalizeRelativeDir(relativeDir)
    withContext(ioContext) {
      var size = 0
      dataStore.edit { prefs ->
        val updated = (prefs[KEY_EXCLUDED_DIRS].orEmpty() + normalized).sorted().toSet()
        prefs[KEY_EXCLUDED_DIRS] = updated
        size = updated.size
      }
      logcat(LogPriority.INFO) { "Added excluded dir: path=$normalized, count=$size" }
    }
  }

  override suspend fun removeExcludedDir(relativeDir: String) {
    val normalized = normalizeRelativeDir(relativeDir)
    withContext(ioContext) {
      var size = 0
      dataStore.edit { prefs ->
        val updated = (prefs[KEY_EXCLUDED_DIRS].orEmpty() - normalized).sorted().toSet()
        prefs[KEY_EXCLUDED_DIRS] = updated
        size = updated.size
      }
      logcat(LogPriority.INFO) { "Removed excluded dir: path=$normalized, count=$size" }
    }
  }

  override suspend fun setOcrEnabled(enabled: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_OCR_ENABLED] = enabled }
      logcat(LogPriority.INFO) { "Updated preference ocrEnabled=$enabled" }
    }
  }

  override suspend fun setSmartDossierLabelsEnabled(enabled: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_SMART_DOSSIER_LABELS_ENABLED] = enabled }
      logcat(LogPriority.INFO) { "Updated preference smartDossierLabelsEnabled=$enabled" }
    }
  }

  override suspend fun setDeadlineRemindersEnabled(enabled: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_DEADLINE_REMINDERS_ENABLED] = enabled }
      logcat(LogPriority.INFO) { "Updated preference deadlineRemindersEnabled=$enabled" }
    }
  }

  override suspend fun setDuplicateAlertsEnabled(enabled: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_DUPLICATE_ALERTS_ENABLED] = enabled }
      logcat(LogPriority.INFO) { "Updated preference duplicateAlertsEnabled=$enabled" }
    }
  }

  override suspend fun setWeeklyStorageDigestEnabled(enabled: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_WEEKLY_STORAGE_DIGEST_ENABLED] = enabled }
      logcat(LogPriority.INFO) { "Updated preference weeklyStorageDigestEnabled=$enabled" }
    }
  }

  override suspend fun setOnboardingCompleted(completed: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_ONBOARDING_COMPLETED] = completed }
      logcat(LogPriority.INFO) { "Updated preference onboardingCompleted=$completed" }
    }
  }

  override suspend fun setLastStorageDigestNotifiedEpochMillis(epochMillis: Long) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_LAST_STORAGE_DIGEST_NOTIFIED_MS] = epochMillis }
      logcat(LogPriority.INFO) { "Updated preference lastStorageDigestNotifiedEpochMillis=$epochMillis" }
    }
  }

  override suspend fun setHasCompletedFirstSearch(completed: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_HAS_COMPLETED_FIRST_SEARCH] = completed }
      logcat(LogPriority.INFO) { "Updated preference hasCompletedFirstSearch=$completed" }
    }
  }

  override suspend fun setSearchNudgeDismissed(dismissed: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_SEARCH_NUDGE_DISMISSED] = dismissed }
      logcat(LogPriority.INFO) { "Updated preference searchNudgeDismissed=$dismissed" }
    }
  }

  private fun Preferences.toUserPreferences(): UserPreferences = UserPreferences(
    excludedRelativeDirs = this[KEY_EXCLUDED_DIRS].orEmpty(),
    ocrEnabled = this[KEY_OCR_ENABLED] ?: true,
    smartDossierLabelsEnabled = this[KEY_SMART_DOSSIER_LABELS_ENABLED] ?: true,
    deadlineRemindersEnabled = this[KEY_DEADLINE_REMINDERS_ENABLED] ?: true,
    duplicateAlertsEnabled = this[KEY_DUPLICATE_ALERTS_ENABLED] ?: true,
    weeklyStorageDigestEnabled = this[KEY_WEEKLY_STORAGE_DIGEST_ENABLED] ?: true,
    onboardingCompleted = this[KEY_ONBOARDING_COMPLETED] ?: false,
    lastStorageDigestNotifiedEpochMillis = this[KEY_LAST_STORAGE_DIGEST_NOTIFIED_MS],
    hasCompletedFirstSearch = this[KEY_HAS_COMPLETED_FIRST_SEARCH] ?: false,
    searchNudgeDismissed = this[KEY_SEARCH_NUDGE_DISMISSED] ?: false,
  )

  internal companion object {
    const val STORE_FILE_NAME = "semantic_file_manager_prefs"
    val KEY_EXCLUDED_DIRS = stringSetPreferencesKey("excluded_relative_dirs")
    val KEY_OCR_ENABLED = booleanPreferencesKey("ocr_enabled")
    val KEY_SMART_DOSSIER_LABELS_ENABLED = booleanPreferencesKey("smart_dossier_labels_enabled")
    val KEY_DEADLINE_REMINDERS_ENABLED = booleanPreferencesKey("deadline_reminders_enabled")
    val KEY_DUPLICATE_ALERTS_ENABLED = booleanPreferencesKey("duplicate_alerts_enabled")
    val KEY_WEEKLY_STORAGE_DIGEST_ENABLED = booleanPreferencesKey("weekly_storage_digest_enabled")
    val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    val KEY_LAST_STORAGE_DIGEST_NOTIFIED_MS = longPreferencesKey("last_storage_digest_notified_epoch_millis")
    val KEY_HAS_COMPLETED_FIRST_SEARCH = booleanPreferencesKey("has_completed_first_search")
    val KEY_SEARCH_NUDGE_DISMISSED = booleanPreferencesKey("search_nudge_dismissed")

    fun normalizeRelativeDir(raw: String): String {
      val cleaned = raw.trim()
        .replace('\\', '/')
        .replace(Regex("/+"), "/")
        .trim('/')
      require(cleaned.isNotEmpty()) { "Excluded directory path must not be blank." }
      val segments = cleaned.split('/')
      require(segments.none { it == ".." || it == "." }) {
        "Excluded directory path must not contain traversal segments: '$raw'"
      }
      return segments.joinToString("/")
    }
  }
}
