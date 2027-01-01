package dev.bongballe.libs.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Slot-based top app bar with shared defaults exposed on the [SfmTopBar] companion object.
 *
 * Callers supply only the slots they need and can swap any default for custom content without
 * adding layout flags.
 */
@Composable
fun SfmTopBar(
  modifier: Modifier = Modifier,
  navigationIcon: (@Composable () -> Unit)? = null,
  title: (@Composable () -> Unit)? = null,
  actions: (@Composable RowScope.() -> Unit)? = null,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (navigationIcon != null) {
      navigationIcon()
    }
    if (title != null) {
      Box(modifier = Modifier.weight(1f)) {
        title()
      }
    } else {
      Spacer(modifier = Modifier.weight(1f))
    }
    if (actions != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = actions,
      )
    }
  }
}

/** Default slot composables for [SfmTopBar]. */
object SfmTopBarDefaults {
  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.headlineLargeEmphasized,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun CompactTitle(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.headlineSmallEmphasized,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun BackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Back",
  ) {
    Surface(
      onClick = onClick,
      modifier = modifier.size(44.dp),
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_design_arrow_back),
          contentDescription = contentDescription,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }

  @Composable
  fun CloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Close",
  ) {
    Surface(
      onClick = onClick,
      modifier = modifier.size(44.dp),
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerLowest,
      contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_design_close),
          contentDescription = contentDescription,
          modifier = Modifier.size(22.dp),
        )
      }
    }
  }

  @Composable
  fun ActionButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    IconButton(
      onClick = onClick,
      modifier = modifier.size(44.dp),
    ) {
      Icon(
        painter = painterResource(id = iconRes),
        contentDescription = contentDescription,
        tint = LocalContentColor.current,
        modifier = Modifier.size(22.dp),
      )
    }
  }

  @Composable
  fun SettingsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    ActionButton(
      iconRes = R.drawable.ic_design_settings,
      contentDescription = "Settings",
      onClick = onClick,
      modifier = modifier,
    )
  }

  @Composable
  fun ActionPill(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
  ) {
    Surface(
      modifier = modifier,
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
      Row(
        modifier = Modifier.animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec()),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
      )
    }
  }

  @Composable
  fun PillDivider(modifier: Modifier = Modifier) {
    Box(
      modifier = modifier
        .size(width = 1.dp, height = 20.dp)
        .background(MaterialTheme.colorScheme.outlineVariant),
    )
  }
}
