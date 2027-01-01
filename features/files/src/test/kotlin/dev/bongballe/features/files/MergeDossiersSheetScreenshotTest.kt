package dev.bongballe.features.files

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h680dp-xhdpi")
class MergeDossiersSheetScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun merge_dossiers_sheet() {
    val state = sampleFilesUiState(activeLens = FilesLens.DOSSIERS)
    val mergeState = MergeDossiersState(
      anchorDossierId = "dos-apt",
      selectedIds = listOf("dos-apt", "dos-tax"),
      targetName = "Apartment & Taxes",
      hasEditedName = true,
    )
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            MergeDossiersSheetContent(
              dossiers = state.dossiers,
              mergeState = mergeState,
              onToggleDossier = {},
              onTargetNameChange = {},
              onConfirm = {},
              onDismiss = {},
              modifier = Modifier.padding(top = 16.dp),
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
