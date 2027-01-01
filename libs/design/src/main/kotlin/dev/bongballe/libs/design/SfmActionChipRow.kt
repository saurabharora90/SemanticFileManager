package dev.bongballe.libs.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Wrapping row of compact pill action chips for cards and answer surfaces.
 */
@Composable
fun SfmActionChipRow(
  modifier: Modifier = Modifier,
  horizontalSpacing: Dp = 8.dp,
  verticalSpacing: Dp = 8.dp,
  content: @Composable FlowRowScope.() -> Unit,
) {
  FlowRow(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
    verticalArrangement = Arrangement.spacedBy(verticalSpacing),
    content = content,
  )
}

/** Default slot composables for [SfmActionChipRow]. */
object SfmActionChipRowDefaults {
  @Composable
  fun Chip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null,
  ) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val baseContainer = if (emphasized) colors.secondaryContainer else colors.surfaceContainerHigh
    val baseContent = if (emphasized) colors.onSecondaryContainer else colors.onSurface
    val containerColor = if (enabled) baseContainer else baseContainer.copy(alpha = 0.5f)
    val contentColor = if (enabled) baseContent else baseContent.copy(alpha = 0.38f)

    Surface(
      onClick = onClick,
      modifier = modifier,
      enabled = enabled,
      shape = CircleShape,
      color = containerColor,
      contentColor = contentColor,
    ) {
      Row(
        modifier = Modifier
          .defaultMinSize(minHeight = 36.dp)
          .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        leadingIcon?.invoke()
        Text(
          text = label,
          style = typography.labelMediumEmphasized,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }

  @Composable
  fun Icon(
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
  ) {
    Icon(
      painter = painterResource(id = iconRes),
      contentDescription = null,
      modifier = modifier.size(16.dp),
    )
  }
}
