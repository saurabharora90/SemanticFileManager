package dev.bongballe.libs.design

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable as CoreAnimatable

/** Section header row with slot-based title and optional trailing action. */
@Composable
fun SfmSectionHeader(
  title: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  trailingContent: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
      title()
    }
    if (trailingContent != null) {
      trailingContent()
    }
  }
}

/** Default slot composables for [SfmSectionHeader]. */
object SfmSectionHeaderDefaults {
  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.titleSmallEmphasized,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    )
  }
}

enum class SfmBadgeTone {
  Neutral,
  Secondary,
  Warning,
  Error,
  Outline,
}

/** Compact pill badge mapped cleanly to Material 3 color roles. */
@Composable
fun SfmStatusBadge(
  modifier: Modifier = Modifier,
  tone: SfmBadgeTone = SfmBadgeTone.Neutral,
  onClick: (() -> Unit)? = null,
  content: @Composable RowScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val containerColor = when (tone) {
    SfmBadgeTone.Neutral -> colors.surfaceContainerHigh
    SfmBadgeTone.Secondary -> colors.secondaryContainer
    SfmBadgeTone.Warning -> colors.tertiaryContainer
    SfmBadgeTone.Error -> colors.error
    SfmBadgeTone.Outline -> colors.surfaceContainerLowest
  }
  val contentColor = when (tone) {
    SfmBadgeTone.Neutral -> colors.onSurfaceVariant
    SfmBadgeTone.Secondary -> colors.onSecondaryContainer
    SfmBadgeTone.Warning -> colors.onTertiaryContainer
    SfmBadgeTone.Error -> colors.onError
    SfmBadgeTone.Outline -> colors.primary
  }
  val border = if (tone == SfmBadgeTone.Outline) BorderStroke(1.dp, colors.outlineVariant) else null
  val clickModifier = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier

  Surface(
    modifier = modifier,
    shape = CircleShape,
    color = containerColor,
    contentColor = contentColor,
    border = border,
  ) {
    Row(
      modifier = clickModifier.padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      content = content,
    )
  }
}

/** Centered tonal empty-state card with slot-based icon, title, subtitle, and optional action. */
@Composable
fun SfmEmptyStateCard(
  icon: @Composable () -> Unit,
  title: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  subtitle: (@Composable () -> Unit)? = null,
  action: (@Composable () -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = colors.surfaceContainerLow,
    contentColor = colors.onSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      icon()
      title()
      if (subtitle != null) {
        subtitle()
      }
      if (action != null) {
        action()
      }
    }
  }
}

private class ColorAnimationGate(val initialColor: Color) {
  var hasChanged: Boolean = false
  var animatable: CoreAnimatable<Color, AnimationVector4D>? = null
}

@Composable
internal fun rememberDeferredColorOnChange(
  targetValue: Color,
  animationSpec: AnimationSpec<Color>,
): () -> Color {
  val gate = remember { ColorAnimationGate(initialColor = targetValue) }
  if (targetValue != gate.initialColor) {
    gate.hasChanged = true
  }
  if (gate.hasChanged) {
    val animatable = gate.animatable ?: Animatable(gate.initialColor).also { gate.animatable = it }
    val latestSpec by rememberUpdatedState(animationSpec)
    LaunchedEffect(animatable, targetValue) {
      if (animatable.targetValue != targetValue) {
        animatable.animateTo(targetValue, latestSpec)
      }
    }
    return { animatable.value }
  }
  return { gate.initialColor }
}

/** Reusable tonal card row supporting optional click, long-click, selection state, and slots. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SfmListItemCard(
  headlineContent: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
  onLongClick: (() -> Unit)? = null,
  selected: Boolean = false,
  shape: Shape = MaterialTheme.shapes.largeIncreased,
  containerColor: Color = if (selected) {
    MaterialTheme.colorScheme.secondaryContainer
  } else {
    MaterialTheme.colorScheme.surfaceContainerLow
  },
  contentColor: Color = if (selected) {
    MaterialTheme.colorScheme.onSecondaryContainer
  } else {
    MaterialTheme.colorScheme.onSurface
  },
  border: BorderStroke? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
  minHeight: Dp = 56.dp,
  leadingContent: (@Composable () -> Unit)? = null,
  supportingContent: (@Composable () -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
) {
  val motion = MaterialTheme.motionScheme
  val containerColorProvider = rememberDeferredColorOnChange(
    targetValue = containerColor,
    animationSpec = motion.fastEffectsSpec(),
  )
  val interactionModifier = if (onClick != null || onLongClick != null) {
    Modifier.combinedClickable(
      onClick = { onClick?.invoke() },
      onLongClick = onLongClick,
    )
  } else {
    Modifier
  }

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = shape,
    color = Color.Transparent,
    contentColor = contentColor,
    border = border,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .drawBehind { drawRect(color = containerColorProvider()) }
        .then(interactionModifier)
        .defaultMinSize(minHeight = minHeight)
        .padding(contentPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (leadingContent != null) {
        leadingContent()
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        headlineContent()
        if (supportingContent != null) {
          supportingContent()
        }
      }
      if (trailingContent != null) {
        trailingContent()
      }
    }
  }
}
