package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Compact highlight card for a single extracted fact, amount, or date with slot-based label,
 * emphasized value, optional trailing badge, subtitle, and footer actions.
 */
@Composable
fun SfmFactCalloutCard(
  label: @Composable () -> Unit,
  value: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
  contentColor: Color = contentColorFor(containerColor),
  border: BorderStroke? = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
  trailingBadge: (@Composable () -> Unit)? = null,
  subtitle: (@Composable () -> Unit)? = null,
  footerContent: (@Composable () -> Unit)? = null,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.largeIncreased,
    color = containerColor,
    contentColor = contentColor,
    border = border,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          label()
        }
        trailingBadge?.invoke()
      }
      value()
      subtitle?.invoke()
      footerContent?.invoke()
    }
  }
}

/** Default slot composables for [SfmFactCalloutCard]. */
object SfmFactCalloutCardDefaults {
  @Composable
  fun Label(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelLargeEmphasized,
      color = LocalContentColor.current.copy(alpha = 0.85f),
      modifier = modifier,
    )
  }

  @Composable
  fun Value(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.headlineMediumEmphasized,
      color = MaterialTheme.colorScheme.primary,
      modifier = modifier,
    )
  }

  @Composable
  fun Subtitle(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = LocalContentColor.current.copy(alpha = 0.82f),
      modifier = modifier,
    )
  }
}
