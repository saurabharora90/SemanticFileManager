package dev.bongballe.libs.theme

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

@Composable
fun SemanticFileManagerTheme(
  darkTheme: Boolean = false,
  dynamicColor: Boolean = false,
  motionScheme: MotionScheme = MotionScheme.expressive(),
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val configuration = LocalConfiguration.current
  val colorScheme = remember(dynamicColor, darkTheme, context, configuration) {
    when {
      dynamicColor && darkTheme -> dynamicDarkColorScheme(context)
      dynamicColor -> dynamicLightColorScheme(context)
      darkTheme -> darkColorScheme()
      else -> SemanticLightColorScheme
    }
  }

  MaterialExpressiveTheme(
    colorScheme = colorScheme,
    motionScheme = motionScheme,
    shapes = SemanticShapes,
    typography = SemanticTypography,
    content = content,
  )
}
