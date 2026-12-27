package dev.bongballe.libs.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.ComposeContentTestRule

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
