package dev.bongballe.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.UserPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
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
    dataStore.data
      .catch { error ->
        if (error is IOException) {
          logcat(LogPriority.WARN) { "Failed to read UserPreferences DataStore; using defaults: ${error.asLog()}" }
          emit(emptyPreferences())
        } else {
          throw error
        }
      }
      .map { prefs -> prefs.toUserPreferences() }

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

  override suspend fun setOvernightEnrichmentEnabled(enabled: Boolean) {
    withContext(ioContext) {
      dataStore.edit { it[KEY_OVERNIGHT_ENRICHMENT_ENABLED] = enabled }
      logcat(LogPriority.INFO) { "Updated preference overnightEnrichmentEnabled=$enabled" }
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

  private fun Preferences.toUserPreferences(): UserPreferences = UserPreferences(
    excludedRelativeDirs = this[KEY_EXCLUDED_DIRS].orEmpty(),
    ocrEnabled = this[KEY_OCR_ENABLED] ?: true,
    overnightEnrichmentEnabled = this[KEY_OVERNIGHT_ENRICHMENT_ENABLED] ?: true,
    deadlineRemindersEnabled = this[KEY_DEADLINE_REMINDERS_ENABLED] ?: true,
    duplicateAlertsEnabled = this[KEY_DUPLICATE_ALERTS_ENABLED] ?: true,
    weeklyStorageDigestEnabled = this[KEY_WEEKLY_STORAGE_DIGEST_ENABLED] ?: true,
  )

  internal companion object {
    const val STORE_FILE_NAME = "semantic_file_manager_prefs"
    val KEY_EXCLUDED_DIRS = stringSetPreferencesKey("excluded_relative_dirs")
    val KEY_OCR_ENABLED = booleanPreferencesKey("ocr_enabled")
    val KEY_OVERNIGHT_ENRICHMENT_ENABLED = booleanPreferencesKey("overnight_enrichment_enabled")
    val KEY_DEADLINE_REMINDERS_ENABLED = booleanPreferencesKey("deadline_reminders_enabled")
    val KEY_DUPLICATE_ALERTS_ENABLED = booleanPreferencesKey("duplicate_alerts_enabled")
    val KEY_WEEKLY_STORAGE_DIGEST_ENABLED = booleanPreferencesKey("weekly_storage_digest_enabled")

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
