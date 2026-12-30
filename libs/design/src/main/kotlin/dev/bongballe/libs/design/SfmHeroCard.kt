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
 * Tonal hero card with slot-based eyebrow, title, subtitle, trailing badge/visual, supporting
 * content, and primary action row.
 */
@Composable
fun SfmHeroCard(
  title: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
  contentColor: Color = contentColorFor(containerColor),
  border: BorderStroke? = null,
  eyebrow: (@Composable () -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
  subtitle: (@Composable () -> Unit)? = null,
  supportingContent: (@Composable () -> Unit)? = null,
  actionContent: (@Composable () -> Unit)? = null,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = containerColor,
    contentColor = contentColor,
    border = border,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          if (eyebrow != null) {
            eyebrow()
          }
          title()
          if (subtitle != null) {
            subtitle()
          }
        }
        if (trailingContent != null) {
          trailingContent()
        }
      }
      if (supportingContent != null) {
        supportingContent()
      }
      if (actionContent != null) {
        actionContent()
      }
    }
  }
}

/** Default slot composables for [SfmHeroCard]. */
object SfmHeroCardDefaults {
  @Composable
  fun Eyebrow(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelLarge,
      color = LocalContentColor.current.copy(alpha = 0.85f),
      modifier = modifier,
    )
  }

  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.titleLargeEmphasized,
      modifier = modifier,
    )
  }

  @Composable
  fun DisplayMetric(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.displaySmallEmphasized,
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
      style = MaterialTheme.typography.bodyMedium,
      color = LocalContentColor.current.copy(alpha = 0.88f),
      modifier = modifier,
    )
  }
}
