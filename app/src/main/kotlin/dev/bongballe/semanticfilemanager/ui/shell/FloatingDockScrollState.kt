package dev.bongballe.semanticfilemanager.ui.shell

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Tracks scroll-driven collapse and expand state for the floating bottom dock using hysteresis.
 *
 * The [nestedScrollConnection] is strictly passive and tracks total vertical deltas consumed by
 * descendants, including pre-scroll consumers such as collapsible top headers.
 */
@Stable
class FloatingDockScrollState(
  private val collapseThresholdPx: Float,
  private val expandThresholdPx: Float,
  private val canCollapse: () -> Boolean = { true },
  private val isEnabled: () -> Boolean = { true },
  initialCollapsed: Boolean = false,
) {
  var isCollapsed: Boolean by mutableStateOf(initialCollapsed)
    private set

  private var accumulatedDeltaPx: Float = 0f
  private var pendingPreScrollY: Float? = null

  val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
      if (!isEnabled()) return Offset.Zero
      pendingPreScrollY = available.y
      return Offset.Zero
    }

    override fun onPostScroll(
      consumed: Offset,
      available: Offset,
      source: NestedScrollSource,
    ): Offset {
      val preY = pendingPreScrollY
      pendingPreScrollY = null
      if (!isEnabled()) return Offset.Zero

      val actualConsumedY = if (
        preY != null &&
        (available.y == 0f || (preY * available.y >= 0f && abs(available.y) <= abs(preY)))
      ) {
        preY - available.y
      } else {
        consumed.y
      }

      if (actualConsumedY < 0f) {
        if (!canCollapse()) return Offset.Zero
        if (accumulatedDeltaPx > 0f) accumulatedDeltaPx = 0f
        accumulatedDeltaPx += actualConsumedY
        if (accumulatedDeltaPx <= -collapseThresholdPx) {
          isCollapsed = true
          accumulatedDeltaPx = 0f
        }
      } else if (actualConsumedY > 0f) {
        if (accumulatedDeltaPx < 0f) accumulatedDeltaPx = 0f
        accumulatedDeltaPx += actualConsumedY
        if (accumulatedDeltaPx >= expandThresholdPx) {
          isCollapsed = false
          accumulatedDeltaPx = 0f
        }
      }
      return Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
      pendingPreScrollY = null
      accumulatedDeltaPx = 0f
      return Velocity.Zero
    }
  }

  fun expand() {
    accumulatedDeltaPx = 0f
    pendingPreScrollY = null
    isCollapsed = false
  }

  fun collapse() {
    accumulatedDeltaPx = 0f
    pendingPreScrollY = null
    if (canCollapse()) {
      isCollapsed = true
    }
  }
}

@Composable
fun rememberFloatingDockScrollState(
  enabled: Boolean = true,
  initialCollapsed: Boolean = false,
  collapseThreshold: Dp = 24.dp,
  expandThreshold: Dp = 16.dp,
): FloatingDockScrollState {
  val density = LocalDensity.current
  val collapseThresholdPx = with(density) { collapseThreshold.toPx() }
  val expandThresholdPx = with(density) { expandThreshold.toPx() }
  val isInspectionMode = LocalInspectionMode.current
  val context = LocalContext.current
  val accessibilityManager = remember(context, isInspectionMode) {
    if (isInspectionMode) null else context.getSystemService(AccessibilityManager::class.java)
  }
  var touchExplorationEnabled by remember(accessibilityManager) {
    mutableStateOf(accessibilityManager?.isTouchExplorationEnabled == true)
  }

  val latestEnabled by rememberUpdatedState(enabled)
  val latestCanCollapse by rememberUpdatedState(!touchExplorationEnabled)
  val state = remember(collapseThresholdPx, expandThresholdPx) {
    FloatingDockScrollState(
      collapseThresholdPx = collapseThresholdPx,
      expandThresholdPx = expandThresholdPx,
      canCollapse = { latestCanCollapse },
      isEnabled = { latestEnabled },
      initialCollapsed = initialCollapsed,
    )
  }
  val latestState by rememberUpdatedState(state)

  if (accessibilityManager != null) {
    DisposableEffect(accessibilityManager) {
      touchExplorationEnabled = accessibilityManager.isTouchExplorationEnabled
      val listener = AccessibilityManager.TouchExplorationStateChangeListener { active ->
        touchExplorationEnabled = active
        if (active) {
          latestState.expand()
        }
      }
      accessibilityManager.addTouchExplorationStateChangeListener(listener)
      onDispose {
        accessibilityManager.removeTouchExplorationStateChangeListener(listener)
      }
    }
  }

  if (touchExplorationEnabled) {
    SideEffect(state) {
      state.expand()
    }
  }

  return state
}
