package dev.bongballe.libs.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziRule
import java.io.File

@OptIn(ExperimentalRoborazziApi::class)
internal fun themeRoborazziRule(): RoborazziRule = RoborazziRule(
  options = RoborazziRule.Options(
    outputDirectoryPath = "src/test/screenshots",
    outputFileProvider = { description, outputDirectory, fileExtension ->
      File(
        outputDirectory,
        "${description.testClass.name}.${description.methodName}.$fileExtension",
      )
    },
    roborazziOptions = RoborazziOptions(
      compareOptions = RoborazziOptions.CompareOptions(
        imageComparator = SimpleImageComparator(maxDistance = 0.007F, hShift = 2, vShift = 2),
      ),
    ),
  ),
)

internal fun ComposeContentTestRule.setThemeTestContent(content: @Composable () -> Unit) {
  setContent {
    CompositionLocalProvider(LocalInspectionMode provides true) {
      SemanticFileManagerTheme(dynamicColor = false) {
        Surface(
          color = MaterialTheme.colorScheme.surface,
          contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
          content()
        }
      }
    }
  }
}
