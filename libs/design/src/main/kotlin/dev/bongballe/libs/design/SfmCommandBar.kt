package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Floating pill search/ask bar with slot-based leading, content, and trailing regions. */
@Composable
fun SfmCommandBar(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = SfmCommandBarDefaults.ContentPadding,
  horizontalSpacing: Dp = 12.dp,
  shadowElevation: Dp = 0.dp,
  leadingContent: (@Composable () -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
  content: @Composable RowScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .height(56.dp),
    shape = CircleShape,
    color = colors.surfaceContainerLowest,
    contentColor = colors.onSurfaceVariant,
    border = BorderStroke(1.dp, colors.outlineVariant),
    shadowElevation = shadowElevation,
  ) {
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
  }
}

/** Default slot composables for [SfmCommandBar]. */
object SfmCommandBarDefaults {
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
      color = MaterialTheme.colorScheme.onSurfaceVariant,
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
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
}
