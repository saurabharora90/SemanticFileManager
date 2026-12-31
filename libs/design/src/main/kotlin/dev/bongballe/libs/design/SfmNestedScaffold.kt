// Copyright 2023, Christopher Banes and the Tivi project contributors
// SPDX-License-Identifier: Apache-2.0
//
// Adapted from https://github.com/chrisbanes/tivi/blob/main/common/ui/compose/src/commonMain/kotlin/app/tivi/common/compose/NestedScaffold.kt

package dev.bongballe.libs.design

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.MutableWindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

@Suppress("CompositionLocalAllowlist")
private val LocalScaffoldContentPadding = staticCompositionLocalOf { PaddingValues(0.dp) }

private class InsetsKeyHolder(var contentWindowInsets: WindowInsets, var upstreamContentPadding: PaddingValues)

/**
 * Material 3 [Scaffold] variant that supports nesting by compounding upstream scaffold padding with
 * [contentWindowInsets] so nested snackbars and scrolling content stay clear of outer bars and
 * system bars.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SfmNestedScaffold(
  modifier: Modifier = Modifier,
  topBar: @Composable () -> Unit = {},
  bottomBar: @Composable () -> Unit = {},
  snackbarHost: @Composable () -> Unit = {},
  floatingActionButton: @Composable () -> Unit = {},
  floatingActionButtonPosition: FabPosition = FabPosition.End,
  containerColor: Color = MaterialTheme.colorScheme.surface,
  contentColor: Color = contentColorFor(containerColor),
  contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
  content: @Composable (PaddingValues) -> Unit,
) {
  val upstreamContentPadding = LocalScaffoldContentPadding.current
  val layoutDirection = LocalLayoutDirection.current

  val insets = remember {
    MutableWindowInsets(
      contentWindowInsets.add(PaddingValuesInsets(upstreamContentPadding)),
    )
  }
  val keyHolder = remember { InsetsKeyHolder(contentWindowInsets, upstreamContentPadding) }

  SideEffect(contentWindowInsets, upstreamContentPadding) {
    if (keyHolder.contentWindowInsets != contentWindowInsets ||
      keyHolder.upstreamContentPadding != upstreamContentPadding
    ) {
      keyHolder.contentWindowInsets = contentWindowInsets
      keyHolder.upstreamContentPadding = upstreamContentPadding
      insets.insets = contentWindowInsets.add(PaddingValuesInsets(upstreamContentPadding))
    }
  }

  Scaffold(
    modifier = modifier,
    topBar = topBar,
    bottomBar = bottomBar,
    snackbarHost = snackbarHost,
    floatingActionButton = floatingActionButton,
    floatingActionButtonPosition = floatingActionButtonPosition,
    containerColor = containerColor,
    contentColor = contentColor,
    contentWindowInsets = insets,
  ) { contentPadding ->
    val contentPaddingMinusInsets = contentPadding.minus(
      contentWindowInsets.asPaddingValues(),
      layoutDirection,
    )

    CompositionLocalProvider(LocalScaffoldContentPadding provides contentPaddingMinusInsets) {
      content(contentPadding)
    }
  }
}

fun PaddingValues.plus(
  plus: PaddingValues,
  layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): PaddingValues = PaddingValues(
  start = calculateStartPadding(layoutDirection) + plus.calculateStartPadding(layoutDirection),
  top = calculateTopPadding() + plus.calculateTopPadding(),
  end = calculateEndPadding(layoutDirection) + plus.calculateEndPadding(layoutDirection),
  bottom = calculateBottomPadding() + plus.calculateBottomPadding(),
)

fun PaddingValues.minus(
  other: PaddingValues,
  layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): PaddingValues = PaddingValues(
  start = (calculateStartPadding(layoutDirection) - other.calculateStartPadding(layoutDirection)).coerceAtLeast(0.dp),
  top = (calculateTopPadding() - other.calculateTopPadding()).coerceAtLeast(0.dp),
  end = (calculateEndPadding(layoutDirection) - other.calculateEndPadding(layoutDirection)).coerceAtLeast(0.dp),
  bottom = (calculateBottomPadding() - other.calculateBottomPadding()).coerceAtLeast(0.dp),
)

@Stable
private data class PaddingValuesInsets(private val paddingValues: PaddingValues) : WindowInsets {
  override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int = with(density) {
    paddingValues.calculateLeftPadding(layoutDirection).roundToPx()
  }

  override fun getTop(density: Density): Int = with(density) {
    paddingValues.calculateTopPadding().roundToPx()
  }

  override fun getRight(density: Density, layoutDirection: LayoutDirection): Int = with(density) {
    paddingValues.calculateRightPadding(layoutDirection).roundToPx()
  }

  override fun getBottom(density: Density): Int = with(density) {
    paddingValues.calculateBottomPadding().roundToPx()
  }
}
