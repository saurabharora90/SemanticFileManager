package dev.bongballe.libs.theme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziRule
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h960dp-xhdpi")
class ThemeScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @OptIn(ExperimentalRoborazziApi::class)
  @get:Rule
  val roborazziRule = RoborazziRule(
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

  @Test
  fun light_theme_showcase() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        ThemeShowcasePreview()
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}
