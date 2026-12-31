package dev.bongballe.libs.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Floating pill search/ask bar with slot-based leading, content, trailing, and collapsed regions. */
@Composable
fun SfmCommandBar(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  expanded: Boolean = true,
  contentPadding: PaddingValues = SfmCommandBarDefaults.ContentPadding,
  horizontalSpacing: Dp = 12.dp,
  shadowElevation: Dp = 0.dp,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
  contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  border: BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  leadingContent: (@Composable () -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
  collapsedContent: (@Composable () -> Unit)? = null,
  content: @Composable RowScope.() -> Unit,
) {
  val motion = MaterialTheme.motionScheme
  val showExpanded = expanded || collapsedContent == null
  val animatedContainerColor by animateColorAsState(
    targetValue = containerColor,
    animationSpec = motion.fastEffectsSpec(),
    label = "commandBarContainerColor",
  )
  val animatedContentColor by animateColorAsState(
    targetValue = contentColor,
    animationSpec = motion.fastEffectsSpec(),
    label = "commandBarContentColor",
  )
  val borderColor = (border.brush as? SolidColor)?.value
  val animatedBorder = if (borderColor != null) {
    val resolvedBorderColor by animateColorAsState(
      targetValue = borderColor,
      animationSpec = motion.fastEffectsSpec(),
      label = "commandBarBorderColor",
    )
    BorderStroke(border.width, resolvedBorderColor)
  } else {
    border
  }
  Surface(
    onClick = onClick,
    modifier = modifier.then(
      if (showExpanded) {
        Modifier
          .fillMaxWidth()
          .height(SfmCommandBarDefaults.Height)
      } else {
        Modifier.size(SfmCommandBarDefaults.Height)
      },
    ),
    shape = CircleShape,
    color = animatedContainerColor,
    contentColor = animatedContentColor,
    border = animatedBorder,
    shadowElevation = shadowElevation,
  ) {
    AnimatedContent(
      targetState = showExpanded,
      transitionSpec = {
        val transition = if (targetState) {
          fadeIn(motion.defaultEffectsSpec()) togetherWith (
            fadeOut(motion.fastEffectsSpec()) +
              scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f)
            )
        } else {
          (
            fadeIn(motion.defaultEffectsSpec()) +
              scaleIn(motion.defaultSpatialSpec(), initialScale = 0.78f)
            ) togetherWith fadeOut(motion.fastEffectsSpec())
        }
        transition using SizeTransform(clip = false)
      },
      contentAlignment = Alignment.Center,
      label = "commandBarExpanded",
    ) { isExpanded ->
      if (isExpanded) {
        Row(
          modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
        ) {
          if (leadingContent != null) {
            leadingContent()
          }
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
          )
          if (trailingContent != null) {
            trailingContent()
          }
        }
      } else {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          collapsedContent?.invoke()
        }
      }
    }
  }
}

/** Default slot composables for [SfmCommandBar]. */
object SfmCommandBarDefaults {
  val Height: Dp = 56.dp
  val ContentPadding: PaddingValues = PaddingValues(horizontal = 20.dp)

  @Composable
  fun Placeholder(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = LocalContentColor.current,
  ) {
    Text(
      text = text,
      style = style,
      color = color,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun SearchIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
  ) {
    Icon(
      painter = painterResource(id = R.drawable.ic_design_search),
      contentDescription = null,
      tint = tint,
      modifier = modifier.size(22.dp),
    )
  }

  @Composable
  fun SparkleIcon(modifier: Modifier = Modifier) {
    Icon(
      painter = painterResource(id = R.drawable.ic_design_sparkle),
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = modifier.size(22.dp),
    )
  }

  @Composable
  fun SearchSparkleIcon(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
  ) {
    val semanticsModifier = if (contentDescription != null) {
      Modifier.semantics {
        this.contentDescription = contentDescription
        this.role = Role.Image
      }
    } else {
      Modifier
    }
    Box(
      modifier = modifier
        .size(24.dp)
        .then(semanticsModifier),
    ) {
      Icon(
        painter = painterResource(id = R.drawable.ic_design_search),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
          .size(22.dp)
          .align(AbsoluteAlignment.BottomLeft),
      )
      Icon(
        painter = painterResource(id = R.drawable.ic_design_sparkle),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .size(11.dp)
          .align(AbsoluteAlignment.TopRight),
      )
    }
  }
}
