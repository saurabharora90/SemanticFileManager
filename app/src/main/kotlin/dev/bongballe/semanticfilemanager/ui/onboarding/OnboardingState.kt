package dev.bongballe.semanticfilemanager.ui.onboarding

import dev.bongballe.libs.model.IndexProgress

enum class OnboardingStep {
  Features,
  StorageAccess,
  Notifications,
}

internal enum class AppEntryDestination {
  Loading,
  Onboarding,
  AppShell,
}

internal fun resolveAppEntryDestination(
  preferencesLoaded: Boolean,
  onboardingCompleted: Boolean,
  hasAllFilesAccess: Boolean,
  needsNotificationPrompt: Boolean,
): AppEntryDestination = when {
  !preferencesLoaded -> AppEntryDestination.Loading
  !hasAllFilesAccess -> AppEntryDestination.Onboarding
  !onboardingCompleted && needsNotificationPrompt -> AppEntryDestination.Onboarding
  else -> AppEntryDestination.AppShell
}

internal fun resolveInitialOnboardingStep(
  onboardingCompleted: Boolean,
  hasAllFilesAccess: Boolean,
): OnboardingStep = when {
  hasAllFilesAccess -> OnboardingStep.Notifications
  onboardingCompleted -> OnboardingStep.StorageAccess
  else -> OnboardingStep.Features
}

internal fun formatIndexingStatusPillText(indexProgress: IndexProgress): String = when (indexProgress) {
  is IndexProgress.Indexing if indexProgress.totalCount > 0 ->
    "Indexing ${indexProgress.processedCount} of ${indexProgress.totalCount} documents..."
  is IndexProgress.Completed -> "Documents indexed locally"
  else -> "Indexing your documents locally..."
}
