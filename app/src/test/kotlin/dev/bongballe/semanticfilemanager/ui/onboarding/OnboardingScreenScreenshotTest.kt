package dev.bongballe.semanticfilemanager.ui.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class OnboardingScreenScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun onboarding_slide_search_ocr() {
    captureStep(
      step = OnboardingStep.Features,
      featurePage = 0,
    )
  }

  @Test
  fun onboarding_slide_share_clean() {
    captureStep(
      step = OnboardingStep.Features,
      featurePage = 1,
    )
  }

  @Test
  fun onboarding_slide_living_dossiers() {
    captureStep(
      step = OnboardingStep.Features,
      featurePage = 2,
    )
  }

  @Test
  fun onboarding_step_storage_access() {
    captureStep(step = OnboardingStep.StorageAccess)
  }

  @Test
  fun onboarding_step_notifications() {
    captureStep(
      step = OnboardingStep.Notifications,
      hasAllFilesAccess = true,
      indexProgress = IndexProgress.Indexing(
        processedCount = 18,
        totalCount = 42,
        currentDocumentName = "policy-2026.pdf",
      ),
    )
  }

  private fun captureStep(
    step: OnboardingStep,
    featurePage: Int = 0,
    hasAllFilesAccess: Boolean = false,
    indexProgress: IndexProgress = IndexProgress.Idle,
  ) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          OnboardingScreen(
            hasAllFilesAccess = hasAllFilesAccess,
            onboardingCompleted = false,
            showNotificationStep = true,
            indexProgress = indexProgress,
            onGrantAccessClick = {},
            onAllowNotificationsClick = {},
            onSkipNotificationsClick = {},
            initialStep = step,
            initialFeaturePage = featurePage,
          )
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
