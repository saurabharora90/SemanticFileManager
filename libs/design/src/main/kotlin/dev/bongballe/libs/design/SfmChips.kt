package dev.bongballe.libs.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Horizontal pill chip row using shared design spacing and padding defaults. */
@Composable
fun SfmChipRow(
  modifier: Modifier = Modifier,
  listState: LazyListState = rememberLazyListState(),
  contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
  horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(6.dp),
  content: LazyListScope.() -> Unit,
) {
  LazyRow(
    modifier = modifier,
    state = listState,
    contentPadding = contentPadding,
    horizontalArrangement = horizontalArrangement,
    content = content,
  )
}

/** Pill filter chip with optional leading slot and companion default label composable. */
@Composable
fun SfmFilterChip(
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  showSelectedIcon: Boolean = true,
  leadingContent: (@Composable () -> Unit)? = null,
  label: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val containerColor by animateColorAsState(
    targetValue = if (selected) colors.onSurface else colors.surfaceContainerHigh,
    animationSpec = motion.fastEffectsSpec(),
    label = "filterChipContainerColor",
  )
  val contentColor by animateColorAsState(
    targetValue = if (selected) colors.surface else colors.onSurface,
    animationSpec = motion.fastEffectsSpec(),
    label = "filterChipContentColor",
  )

  Surface(
    onClick = onClick,
    modifier = modifier,
    shape = CircleShape,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (leadingContent != null) {
        leadingContent()
        Spacer(modifier = Modifier.width(5.dp))
      } else if (showSelectedIcon) {
        AnimatedVisibility(
          visible = selected,
          enter = fadeIn(motion.fastEffectsSpec()) +
            expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.Start) +
            scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f),
          exit = fadeOut(motion.fastEffectsSpec()) +
            shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.Start) +
            scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f),
          label = "filterChipCheckIcon",
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              painter = painterResource(id = R.drawable.ic_design_check),
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
          }
        }
      }
      label()
    }
  }
}

/** Default slot composables for [SfmFilterChip]. */
object SfmFilterChipDefaults {
  @Composable
  fun Label(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
  ) {
    val typography = MaterialTheme.typography
    Text(
      text = text,
      style = if (selected) typography.labelLargeEmphasized else typography.labelLarge,
      maxLines = 1,
      modifier = modifier,
    )
  }
}
