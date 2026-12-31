package dev.bongballe.data.preferences

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.UserPreferences
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class DefaultUserPreferencesRepositoryTest {

  private lateinit var tempDir: File
  private lateinit var storeFile: File
  private val scopes = mutableListOf<CoroutineScope>()

  @Before
  fun setUp() {
    tempDir = Files.createTempDirectory("sfm_prefs_test").toFile()
    storeFile = File(tempDir, "prefs.preferences_pb")
  }

  @After
  fun tearDown() {
    scopes.forEach { it.cancel() }
    scopes.clear()
    tempDir.deleteRecursively()
  }

  private fun createRepository(): DefaultUserPreferencesRepository {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scopes.add(scope)
    val dataStore = PreferenceDataStoreFactory.create(
      scope = scope,
      produceFile = { storeFile },
    )
    return DefaultUserPreferencesRepository(dataStore = dataStore, ioContext = Dispatchers.Unconfined)
  }

  @Test
  fun defaults_matchExpectedSafeSettings() {
    runBlocking {
      val repo = createRepository()
      assertThat(repo.getPreferences()).isEqualTo(UserPreferences())
      assertThat(repo.preferences.first()).isEqualTo(UserPreferences())
    }
  }

  @Test
  fun excludedDirs_normalizesPathsRejectsTraversalAndPersists() {
    runBlocking {
      val repo = createRepository()
      repo.addExcludedDir("/Documents//Private\\Taxes/")
      repo.addExcludedDir("DCIM/Work")
      repo.addExcludedDir("Documents/Private/Taxes")

      assertThat(repo.getPreferences().excludedRelativeDirs)
        .containsExactly("DCIM/Work", "Documents/Private/Taxes")

      assertThrows(IllegalArgumentException::class.java) {
        DefaultUserPreferencesRepository.normalizeRelativeDir("   ")
      }
      assertThrows(IllegalArgumentException::class.java) {
        DefaultUserPreferencesRepository.normalizeRelativeDir("Documents/../Secrets")
      }
      assertThrows(IllegalArgumentException::class.java) {
        DefaultUserPreferencesRepository.normalizeRelativeDir("./Private")
      }

      repo.removeExcludedDir("/DCIM/Work/")
      assertThat(repo.getPreferences().excludedRelativeDirs).containsExactly("Documents/Private/Taxes")

      // Close the first DataStore before creating a second instance over the same file.
      closeScopes()
      val reloaded = createRepository()
      assertThat(reloaded.getPreferences().excludedRelativeDirs).containsExactly("Documents/Private/Taxes")
    }
  }

  @Test
  fun toggles_persistAcrossInstances() {
    runBlocking {
      val repo = createRepository()
      assertThat(repo.getPreferences().onboardingCompleted).isFalse()

      repo.setOcrEnabled(false)
      repo.setSmartDossierLabelsEnabled(false)
      repo.setDeadlineRemindersEnabled(false)
      repo.setDuplicateAlertsEnabled(false)
      repo.setWeeklyStorageDigestEnabled(false)
      repo.setOnboardingCompleted(true)
      repo.setLastStorageDigestNotifiedEpochMillis(1_735_000_000_000L)
      repo.setHasCompletedFirstSearch(true)
      repo.setSearchNudgeDismissed(true)

      val updated = repo.getPreferences()
      assertThat(updated.ocrEnabled).isFalse()
      assertThat(updated.smartDossierLabelsEnabled).isFalse()
      assertThat(updated.deadlineRemindersEnabled).isFalse()
      assertThat(updated.duplicateAlertsEnabled).isFalse()
      assertThat(updated.weeklyStorageDigestEnabled).isFalse()
      assertThat(updated.onboardingCompleted).isTrue()
      assertThat(updated.lastStorageDigestNotifiedEpochMillis).isEqualTo(1_735_000_000_000L)
      assertThat(updated.hasCompletedFirstSearch).isTrue()
      assertThat(updated.searchNudgeDismissed).isTrue()

      closeScopes()
      val reloaded = createRepository()
      assertThat(reloaded.getPreferences()).isEqualTo(updated)
    }
  }

  private suspend fun closeScopes() {
    scopes.forEach { scope ->
      val job = scope.coroutineContext[Job]
      scope.cancel()
      job?.join()
    }
    scopes.clear()
  }
}
