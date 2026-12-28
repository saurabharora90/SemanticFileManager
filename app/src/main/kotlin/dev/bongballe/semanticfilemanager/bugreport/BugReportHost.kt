package dev.bongballe.semanticfilemanager.bugreport

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.bongballe.libs.model.IndexProgress

interface BugReportHost {
  fun installOnAppStartup()

  @Composable
  fun Overlay(
    activity: ComponentActivity,
    indexProgress: IndexProgress,
    modifier: Modifier = Modifier,
  )
}
