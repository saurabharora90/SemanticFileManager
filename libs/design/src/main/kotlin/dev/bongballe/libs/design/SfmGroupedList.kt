package dev.bongballe.libs.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Rounded grouped container used for settings and structured list sections. Pair rows with
 * [SfmGroupedCardDefaults.Divider] to match the expressive segmented-card look.
 */
@Composable
fun SfmGroupedCard(
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
  contentColor: Color = MaterialTheme.colorScheme.onSurface,
  content: @Composable ColumnScope.() -> Unit,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = containerColor,
    contentColor = contentColor,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      content = content,
    )
  }
}

/** Default slot composables for [SfmGroupedCard]. */
object SfmGroupedCardDefaults {
  private val DefaultOuterCorner = 20.dp
  private val DefaultInnerCorner = 4.dp
  private val DefaultSingleShape = RoundedCornerShape(DefaultOuterCorner)
  private val DefaultTopShape = RoundedCornerShape(
    topStart = DefaultOuterCorner,
    topEnd = DefaultOuterCorner,
    bottomStart = DefaultInnerCorner,
    bottomEnd = DefaultInnerCorner,
  )
  private val DefaultBottomShape = RoundedCornerShape(
    topStart = DefaultInnerCorner,
    topEnd = DefaultInnerCorner,
    bottomStart = DefaultOuterCorner,
    bottomEnd = DefaultOuterCorner,
  )
  private val DefaultMiddleShape = RoundedCornerShape(DefaultInnerCorner)

  fun itemShape(
    index: Int,
    count: Int,
    outerCorner: Dp = DefaultOuterCorner,
    innerCorner: Dp = DefaultInnerCorner,
  ): RoundedCornerShape = if (outerCorner == DefaultOuterCorner && innerCorner == DefaultInnerCorner) {
    when {
      count <= 1 -> DefaultSingleShape
      index == 0 -> DefaultTopShape
      index == count - 1 -> DefaultBottomShape
      else -> DefaultMiddleShape
    }
  } else {
    when {
      count <= 1 -> RoundedCornerShape(outerCorner)
      index == 0 -> RoundedCornerShape(
        topStart = outerCorner,
        topEnd = outerCorner,
        bottomStart = innerCorner,
        bottomEnd = innerCorner,
      )
      index == count - 1 -> RoundedCornerShape(
        topStart = innerCorner,
        topEnd = innerCorner,
        bottomStart = outerCorner,
        bottomEnd = outerCorner,
      )
      else -> RoundedCornerShape(innerCorner)
    }
  }

  @Composable
  fun Divider(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surface,
    thickness: Dp = 2.dp,
  ) {
    HorizontalDivider(
      modifier = modifier,
      thickness = thickness,
      color = color,
    )
  }
}

/**
 * Single row inside an [SfmGroupedCard] with slot-based leading, headline, supporting, and trailing
 * content.
 */
@Composable
fun SfmGroupedItem(
  headlineContent: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  leadingContent: (@Composable () -> Unit)? = null,
  supportingContent: (@Composable () -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
) {
  val clickModifier = if (onClick != null) {
    Modifier.clickable(enabled = enabled, onClick = onClick)
  } else {
    Modifier
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .then(clickModifier)
      .heightIn(min = 56.dp)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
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

/** Default slot composables for [SfmGroupedItem]. */
object SfmGroupedItemDefaults {
  @Composable
  fun Headline(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    maxLines: Int = 2,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.titleMediumEmphasized,
      color = color,
      maxLines = maxLines,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun SupportingText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines: Int = 3,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = color,
      maxLines = maxLines,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun Icon(
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  ) {
    Icon(
      painter = painterResource(id = iconRes),
      contentDescription = contentDescription,
      tint = tint,
      modifier = modifier.size(22.dp),
    )
  }

  @Composable
  fun Chevron(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  ) {
    Icon(
      painter = painterResource(id = R.drawable.ic_design_chevron_right),
      contentDescription = null,
      tint = tint,
      modifier = modifier.size(20.dp),
    )
  }

  @Composable
  fun Switch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
  ) {
    val colors = MaterialTheme.colorScheme
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = modifier,
      enabled = enabled,
      colors = SwitchDefaults.colors(
        checkedThumbColor = colors.onPrimary,
        checkedTrackColor = colors.primary,
        checkedIconColor = colors.primary,
        uncheckedThumbColor = colors.outline,
        uncheckedTrackColor = colors.surfaceContainerHighest,
        uncheckedBorderColor = colors.outline,
      ),
      thumbContent = if (checked) {
        {
          Icon(
            painter = painterResource(id = R.drawable.ic_design_check),
            contentDescription = null,
            modifier = Modifier.size(SwitchDefaults.IconSize),
          )
        }
      } else {
        null
      },
    )
  }
}
