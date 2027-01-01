package dev.bongballe.libs.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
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
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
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
  val animatedContainerColor = rememberLazyAnimatedColor(
    targetValue = containerColor,
    animationSpec = motion.fastEffectsSpec(),
  )
  val borderColor = (border.brush as? SolidColor)?.value
  val animatedBorderColor = if (borderColor != null) {
    rememberLazyAnimatedColor(
      targetValue = borderColor,
      animationSpec = motion.fastEffectsSpec(),
    )
  } else {
    null
  }
  val borderModifier = if (animatedBorderColor != null) {
    Modifier.drawWithContent {
      drawContent()
      val strokePx = border.width.toPx()
      val half = strokePx / 2f
      drawRoundRect(
        color = animatedBorderColor.value,
        topLeft = Offset(half, half),
        size = Size(size.width - strokePx, size.height - strokePx),
        cornerRadius = CornerRadius((size.minDimension - strokePx) / 2f),
        style = Stroke(width = strokePx),
      )
    }
  } else {
    Modifier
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
    color = Color.Transparent,
    contentColor = contentColor,
    border = if (animatedBorderColor == null) border else null,
    shadowElevation = shadowElevation,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .drawShapedBackground(CircleShape) { animatedContainerColor.value }
        .then(borderModifier),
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
  ) {
    Text(
      text = text,
      style = style,
      color = LocalContentColor.current,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun SearchIcon(modifier: Modifier = Modifier) {
    Icon(
      painter = painterResource(id = R.drawable.ic_design_search),
      contentDescription = null,
      tint = LocalContentColor.current,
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
        tint = LocalContentColor.current,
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
