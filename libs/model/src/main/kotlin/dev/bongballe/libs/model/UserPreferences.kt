package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

/**
 * Persisted user preferences for indexing, on-device intelligence, and proactive notifications.
 */
@Serializable
data class UserPreferences(
  val excludedRelativeDirs: Set<String> = emptySet(),
  val ocrEnabled: Boolean = true,
  val smartDossierLabelsEnabled: Boolean = true,
  val deadlineRemindersEnabled: Boolean = true,
  val duplicateAlertsEnabled: Boolean = true,
  val weeklyStorageDigestEnabled: Boolean = true,
  val onboardingCompleted: Boolean = false,
  val lastStorageDigestNotifiedEpochMillis: Long? = null,
  val hasCompletedFirstSearch: Boolean = false,
  val searchNudgeDismissed: Boolean = false,
)
