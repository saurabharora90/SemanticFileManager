package dev.bongballe.semanticfilemanager.bugreport

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.bongballe.libs.model.IndexProgress
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class NoOpBugReportHost : BugReportHost {
  override fun installOnAppStartup() = Unit

  @Composable
  override fun Overlay(
    activity: ComponentActivity,
    indexProgressProvider: () -> IndexProgress,
    modifier: Modifier,
    currentRouteProvider: () -> String?,
  ) = Unit
}
