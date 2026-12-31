package dev.bongballe.libs.design

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import kotlinx.coroutines.delay

object SfmSnackbarHostDefaults {
  const val SHORT_DURATION_MILLIS: Long = 2_000L
  const val LONG_DURATION_MILLIS: Long = 4_000L
}

/**
 * Shared [SnackbarHost] wrapper that shortens Material 3's default auto-dismiss timeouts
 * (2 s for [SnackbarDuration.Short], 4 s for [SnackbarDuration.Long]) while still honoring
 * [LocalAccessibilityManager] timeout extensions and [SnackbarDuration.Indefinite].
 */
@Composable
fun SfmSnackbarHost(
  hostState: SnackbarHostState,
  modifier: Modifier = Modifier,
  snackbar: @Composable (SnackbarData) -> Unit = { Snackbar(it) },
) {
  val currentSnackbarData = hostState.currentSnackbarData
  val accessibilityManager = LocalAccessibilityManager.current

  LaunchedEffect(currentSnackbarData, accessibilityManager) {
    if (currentSnackbarData != null) {
      val baseDurationMillis = when (currentSnackbarData.visuals.duration) {
        SnackbarDuration.Short -> SfmSnackbarHostDefaults.SHORT_DURATION_MILLIS
        SnackbarDuration.Long -> SfmSnackbarHostDefaults.LONG_DURATION_MILLIS
        SnackbarDuration.Indefinite -> Long.MAX_VALUE
      }
      if (baseDurationMillis != Long.MAX_VALUE) {
        val durationMillis = accessibilityManager?.calculateRecommendedTimeoutMillis(
          originalTimeoutMillis = baseDurationMillis,
          containsIcons = currentSnackbarData.visuals.withDismissAction,
          containsText = true,
          containsControls = currentSnackbarData.visuals.actionLabel != null,
        ) ?: baseDurationMillis
        delay(durationMillis)
        currentSnackbarData.dismiss()
      }
    }
  }

  SnackbarHost(
    hostState = hostState,
    modifier = modifier,
    snackbar = snackbar,
  )
}
