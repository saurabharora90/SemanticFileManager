package dev.bongballe.libs.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import androidx.compose.animation.Animatable as ColorAnimatable

private class LazyAnimHolder<T>(val initialValue: T) {
  var activated: Boolean = false
  val staticState: State<T> = object : State<T> {
    override val value: T get() = initialValue
  }
}

@Composable
private fun <T, V : AnimationVector> rememberLazyAnimatedValue(
  targetValue: T,
  animationSpec: AnimationSpec<T>,
  createAnimatable: (T) -> Animatable<T, V>,
): State<T> {
  val holder = remember { LazyAnimHolder(targetValue) }
  if (!holder.activated && targetValue == holder.initialValue) {
    return holder.staticState
  }
  SideEffect(Unit) { holder.activated = true }
  val animatable = remember { createAnimatable(holder.initialValue) }
  val channel = remember { Channel<T>(Channel.CONFLATED) }
  val latestSpec by rememberUpdatedState(animationSpec)
  SideEffect(targetValue) {
    channel.trySend(targetValue)
  }
  LaunchedEffect(channel) {
    for (target in channel) {
      val newTarget = channel.tryReceive().getOrNull() ?: target
      launch {
        if (newTarget != animatable.targetValue) {
          animatable.animateTo(newTarget, latestSpec)
        }
      }
    }
  }
  return animatable.asState()
}

/**
 * Animates [targetValue] lazily so items that never change value (for example, unselected rows in
 * a scrolling list) avoid allocating an [Animatable], channel, or [LaunchedEffect] coroutine.
 */
@Composable
fun rememberLazyAnimatedColor(
  targetValue: Color,
  animationSpec: AnimationSpec<Color>,
): State<Color> = rememberLazyAnimatedValue(
  targetValue = targetValue,
  animationSpec = animationSpec,
  createAnimatable = ::ColorAnimatable,
)

/**
 * Animates [targetValue] lazily so items that never change value avoid allocating an [Animatable],
 * channel, or [LaunchedEffect] coroutine.
 */
@Composable
fun rememberLazyAnimatedDp(
  targetValue: Dp,
  animationSpec: AnimationSpec<Dp>,
): State<Dp> = rememberLazyAnimatedValue(
  targetValue = targetValue,
  animationSpec = animationSpec,
  createAnimatable = { initial -> Animatable(initial, Dp.VectorConverter) },
)

/**
 * Animates [targetValue] lazily so items that never change value avoid allocating an [Animatable],
 * channel, or [LaunchedEffect] coroutine.
 */
@Composable
fun rememberLazyAnimatedFloat(
  targetValue: Float,
  animationSpec: AnimationSpec<Float>,
): State<Float> = rememberLazyAnimatedValue(
  targetValue = targetValue,
  animationSpec = animationSpec,
  createAnimatable = ::Animatable,
)

/** Draws a cached [shape] outline filled with the color returned by [colorProvider] in Draw phase. */
internal fun Modifier.drawShapedBackground(
  shape: Shape,
  colorProvider: () -> Color,
): Modifier = drawWithCache {
  val outline = shape.createOutline(size, layoutDirection, this)
  onDrawBehind {
    drawOutline(outline = outline, color = colorProvider())
  }
}
