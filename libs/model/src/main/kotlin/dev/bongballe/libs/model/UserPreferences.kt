package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

/**
 * Persisted user preferences for indexing, on-device intelligence, and proactive notifications.
 * Note: `deadlineRemindersEnabled`, `duplicateAlertsEnabled`, and `weeklyStorageDigestEnabled`
 * are persisted here ahead of the upcoming proactive notification publisher PR.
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
)
