package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Compact 2-column comparison card with a tinted header strip, optional label header and footer
 * actions, and difference highlighting in row defaults.
 */
@Composable
fun SfmComparisonTableCard(
  title: @Composable () -> Unit,
  columnAHeader: @Composable () -> Unit,
  columnBHeader: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
  contentColor: Color = contentColorFor(containerColor),
  border: BorderStroke? = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
  labelHeader: (@Composable () -> Unit)? = null,
  footerContent: (@Composable () -> Unit)? = null,
  rows: @Composable ColumnScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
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
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      title()
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(MaterialTheme.shapes.medium),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerLow)
            .padding(horizontal = 10.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(modifier = Modifier.weight(LABEL_WEIGHT)) {
            labelHeader?.invoke()
          }
          Box(modifier = Modifier.weight(VALUE_WEIGHT)) {
            columnAHeader()
          }
          Box(modifier = Modifier.weight(VALUE_WEIGHT)) {
            columnBHeader()
          }
        }
        Column(
          modifier = Modifier.fillMaxWidth(),
          content = rows,
        )
      }
      footerContent?.invoke()
    }
  }
}

private const val LABEL_WEIGHT = 0.32f
private const val VALUE_WEIGHT = 0.34f

/** Default slot composables for [SfmComparisonTableCard]. */
object SfmComparisonTableCardDefaults {
  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.titleSmallEmphasized,
      modifier = modifier,
    )
  }

  @Composable
  fun ColumnHeader(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmallEmphasized,
      color = if (emphasized) {
        MaterialTheme.colorScheme.primary
      } else {
        LocalContentColor.current.copy(alpha = 0.78f)
      },
      modifier = modifier,
    )
  }

  @Composable
  fun Row(
    label: String,
    valueA: String,
    valueB: String,
    modifier: Modifier = Modifier,
    highlightDifference: Boolean = true,
    showDivider: Boolean = true,
  ) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val changed = highlightDifference && valueA.trim() != valueB.trim()

    Column(modifier = modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = label,
          style = typography.labelMedium,
          color = LocalContentColor.current.copy(alpha = 0.8f),
          modifier = Modifier.weight(LABEL_WEIGHT),
        )
        Text(
          text = valueA,
          style = typography.bodySmall,
          color = LocalContentColor.current.copy(alpha = 0.88f),
          modifier = Modifier.weight(VALUE_WEIGHT),
        )
        Text(
          text = valueB,
          style = if (changed) {
            typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
          } else {
            typography.bodySmall
          },
          color = if (changed) {
            colors.primary
          } else {
            LocalContentColor.current.copy(alpha = 0.88f)
          },
          modifier = Modifier.weight(VALUE_WEIGHT),
        )
      }
      if (showDivider) {
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
      }
    }
  }
}
