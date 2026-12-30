package dev.bongballe.semanticfilemanager.ui.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class OnboardingFlowTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun resolveAppEntryDestination_coversAllStartupAndRevocationCases() {
    assertThat(
      resolveAppEntryDestination(
        preferencesLoaded = false,
        onboardingCompleted = false,
        hasAllFilesAccess = false,
        needsNotificationPrompt = true,
      ),
    ).isEqualTo(AppEntryDestination.Loading)

    assertThat(
      resolveAppEntryDestination(
        preferencesLoaded = true,
        onboardingCompleted = false,
        hasAllFilesAccess = false,
        needsNotificationPrompt = true,
      ),
    ).isEqualTo(AppEntryDestination.Onboarding)

    assertThat(
      resolveAppEntryDestination(
        preferencesLoaded = true,
        onboardingCompleted = true,
        hasAllFilesAccess = false,
        needsNotificationPrompt = false,
      ),
    ).isEqualTo(AppEntryDestination.Onboarding)

    assertThat(
      resolveAppEntryDestination(
        preferencesLoaded = true,
        onboardingCompleted = false,
        hasAllFilesAccess = true,
        needsNotificationPrompt = true,
      ),
    ).isEqualTo(AppEntryDestination.Onboarding)

    assertThat(
      resolveAppEntryDestination(
        preferencesLoaded = true,
        onboardingCompleted = false,
        hasAllFilesAccess = true,
        needsNotificationPrompt = false,
      ),
    ).isEqualTo(AppEntryDestination.AppShell)

    assertThat(
      resolveAppEntryDestination(
        preferencesLoaded = true,
        onboardingCompleted = true,
        hasAllFilesAccess = true,
        needsNotificationPrompt = true,
      ),
    ).isEqualTo(AppEntryDestination.AppShell)
  }

  @Test
  fun resolveInitialOnboardingStep_skipsSlidesForReturningUserAndAdvancesAfterStorageGrant() {
    assertThat(
      resolveInitialOnboardingStep(onboardingCompleted = false, hasAllFilesAccess = false),
    ).isEqualTo(OnboardingStep.Features)

    assertThat(
      resolveInitialOnboardingStep(onboardingCompleted = true, hasAllFilesAccess = false),
    ).isEqualTo(OnboardingStep.StorageAccess)

    assertThat(
      resolveInitialOnboardingStep(onboardingCompleted = false, hasAllFilesAccess = true),
    ).isEqualTo(OnboardingStep.Notifications)
  }

  @Test
  fun formatIndexingStatusPillText_formatsIdleIndexingAndCompletedStates() {
    assertThat(formatIndexingStatusPillText(IndexProgress.Idle))
      .isEqualTo("Indexing your documents locally...")
    assertThat(
      formatIndexingStatusPillText(
        IndexProgress.Indexing(processedCount = 18, totalCount = 42, currentDocumentName = "a.pdf"),
      ),
    ).isEqualTo("Indexing 18 of 42 documents...")
    assertThat(
      formatIndexingStatusPillText(
        IndexProgress.Indexing(processedCount = 0, totalCount = 0, currentDocumentName = null),
      ),
    ).isEqualTo("Indexing your documents locally...")
    assertThat(
      formatIndexingStatusPillText(
        IndexProgress.Completed(indexedCount = 42, skippedCount = 3, removedCount = 0),
      ),
    ).isEqualTo("Documents indexed locally")
  }

  @Test
  fun featurePager_advancesWithNextSwipesBackWithoutBackButtonAndContinuesToStorage() {
    composeTestRule.setContentWithTheme {
      OnboardingScreen(
        hasAllFilesAccess = false,
        onboardingCompleted = false,
        showNotificationStep = true,
        indexProgress = IndexProgress.Idle,
        onGrantAccessClick = {},
        onAllowNotificationsClick = {},
        onSkipNotificationsClick = {},
      )
    }

    composeTestRule.onNodeWithText("Search what's inside\nevery file").assertIsDisplayed()
    composeTestRule.onNodeWithText("Back").assertDoesNotExist()

    composeTestRule.onNodeWithText("Next").performClick()
    composeTestRule.onNodeWithText("Share Clean protects\nsensitive info").assertIsDisplayed()
    composeTestRule.onNodeWithText("ID / Tax number").assertIsDisplayed()
    composeTestRule.onNodeWithText("Back").assertDoesNotExist()

    // Swiping right navigates back naturally without a Back button.
    composeTestRule.onRoot().performTouchInput { swipeRight() }
    composeTestRule.onNodeWithText("Search what's inside\nevery file").assertIsDisplayed()

    composeTestRule.onNodeWithText("Next").performClick()
    composeTestRule.onNodeWithText("Next").performClick()
    composeTestRule.onNodeWithText("Living Dossiers without\nmoving files").assertIsDisplayed()
    composeTestRule.onNodeWithText("Back").assertDoesNotExist()

    composeTestRule.onNodeWithText("Continue").performClick()
    composeTestRule.onNodeWithText("Allow access to your files").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("STEP 1 OF 2 · STORAGE").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Back").assertDoesNotExist()
  }

  @Test
  fun skipFromPager_jumpsStraightToStorageAccessAndHidesStepLabelWhenNoNotifPrompt() {
    var grantClicks = 0
    composeTestRule.setContentWithTheme {
      OnboardingScreen(
        hasAllFilesAccess = false,
        onboardingCompleted = false,
        showNotificationStep = false,
        indexProgress = IndexProgress.Idle,
        onGrantAccessClick = { grantClicks++ },
        onAllowNotificationsClick = {},
        onSkipNotificationsClick = {},
      )
    }

    composeTestRule.onNodeWithText("Skip").performClick()
    composeTestRule.onNodeWithText("Allow access to your files").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("STEP 1 OF 2 · STORAGE").assertDoesNotExist()

    composeTestRule.onNodeWithText("Learn how permissions work").performClick()
    composeTestRule.onNodeWithText("How permissions work").assertIsDisplayed()
    composeTestRule.onNodeWithText("Got it").performClick()

    composeTestRule.onNodeWithText("Grant file access").performClick()
    assertThat(grantClicks).isEqualTo(1)
  }

  @Test
  fun storageGrant_transitionsToNotificationsWithLiveProgressAndFiresCallbacks() {
    var hasAllFilesAccess by mutableStateOf(false)
    var indexProgress by mutableStateOf<IndexProgress>(IndexProgress.Idle)
    var allowClicks = 0
    var skipClicks = 0

    composeTestRule.setContentWithTheme {
      OnboardingScreen(
        hasAllFilesAccess = hasAllFilesAccess,
        onboardingCompleted = false,
        showNotificationStep = true,
        indexProgress = indexProgress,
        onGrantAccessClick = {},
        onAllowNotificationsClick = { allowClicks++ },
        onSkipNotificationsClick = { skipClicks++ },
        initialStep = OnboardingStep.StorageAccess,
      )
    }

    composeTestRule.onNodeWithText("Allow access to your files").performScrollTo().assertIsDisplayed()

    composeTestRule.runOnIdle {
      hasAllFilesAccess = true
      indexProgress = IndexProgress.Indexing(
        processedCount = 12,
        totalCount = 40,
        currentDocumentName = "policy.pdf",
      )
    }

    composeTestRule.onNodeWithText("Stay ahead,\nnever spammed.").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Indexing 12 of 40 documents...").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Back").assertDoesNotExist()

    composeTestRule.onNodeWithText("Allow notifications").performClick()
    composeTestRule.onNodeWithText("Not now").performClick()
    assertThat(allowClicks).isEqualTo(1)
    assertThat(skipClicks).isEqualTo(1)
  }
}
