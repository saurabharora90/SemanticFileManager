package dev.bongballe.libs.theme

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
fun SemanticFileManagerTheme(
  darkTheme: Boolean = false,
  dynamicColor: Boolean = true,
  motionScheme: MotionScheme = MotionScheme.expressive(),
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && darkTheme -> dynamicDarkColorScheme(LocalContext.current)
      dynamicColor -> dynamicLightColorScheme(LocalContext.current)
      darkTheme -> darkColorScheme()
      else -> SemanticLightColorScheme
    }

  MaterialExpressiveTheme(
    colorScheme = colorScheme,
    motionScheme = motionScheme,
    shapes = SemanticShapes,
    typography = SemanticTypography,
    content = content,
  )
}
