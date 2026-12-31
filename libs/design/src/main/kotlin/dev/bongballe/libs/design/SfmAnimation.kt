package dev.bongballe.libs.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector4D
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
import androidx.compose.animation.Animatable as ColorAnimatable

private class LazyAnimHolder<T, V : AnimationVector>(val initialValue: T) {
  var animatable: Animatable<T, V>? = null
  val staticState: State<T> = object : State<T> {
    override val value: T get() = initialValue
  }
}

/**
 * Animates [targetValue] lazily so items that never change value (for example, unselected rows in
 * a scrolling list) avoid allocating an [Animatable], channel, or [LaunchedEffect] coroutine.
 */
@Composable
fun rememberLazyAnimatedColor(
  targetValue: Color,
  animationSpec: AnimationSpec<Color>,
): State<Color> {
  val holder = remember { LazyAnimHolder<Color, AnimationVector4D>(targetValue) }
  if (holder.animatable == null && targetValue == holder.initialValue) {
    return holder.staticState
  }
  val animatable = remember { ColorAnimatable(holder.initialValue) }
  SideEffect { holder.animatable = animatable }
  val latestSpec by rememberUpdatedState(animationSpec)
  LaunchedEffect(targetValue) {
    animatable.animateTo(targetValue, latestSpec)
  }
  return animatable.asState()
}

/**
 * Animates [targetValue] lazily so items that never change value avoid allocating an [Animatable],
 * channel, or [LaunchedEffect] coroutine.
 */
@Composable
fun rememberLazyAnimatedDp(
  targetValue: Dp,
  animationSpec: AnimationSpec<Dp>,
): State<Dp> {
  val holder = remember { LazyAnimHolder<Dp, AnimationVector1D>(targetValue) }
  if (holder.animatable == null && targetValue == holder.initialValue) {
    return holder.staticState
  }
  val animatable = remember { Animatable(holder.initialValue, Dp.VectorConverter) }
  SideEffect { holder.animatable = animatable }
  val latestSpec by rememberUpdatedState(animationSpec)
  LaunchedEffect(targetValue) {
    animatable.animateTo(targetValue, latestSpec)
  }
  return animatable.asState()
}

/**
 * Animates [targetValue] lazily so items that never change value avoid allocating an [Animatable],
 * channel, or [LaunchedEffect] coroutine.
 */
@Composable
fun rememberLazyAnimatedFloat(
  targetValue: Float,
  animationSpec: AnimationSpec<Float>,
): State<Float> {
  val holder = remember { LazyAnimHolder<Float, AnimationVector1D>(targetValue) }
  if (holder.animatable == null && targetValue == holder.initialValue) {
    return holder.staticState
  }
  val animatable = remember { Animatable(holder.initialValue) }
  SideEffect { holder.animatable = animatable }
  val latestSpec by rememberUpdatedState(animationSpec)
  LaunchedEffect(targetValue) {
    animatable.animateTo(targetValue, latestSpec)
  }
  return animatable.asState()
}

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
