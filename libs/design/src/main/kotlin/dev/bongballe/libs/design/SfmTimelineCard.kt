package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
 * Slot-based card presenting chronological milestones or deadlines connected by a vertical rail.
 */
@Composable
fun SfmTimelineCard(
  title: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
  contentColor: Color = contentColorFor(containerColor),
  border: BorderStroke? = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
  headerAction: (@Composable () -> Unit)? = null,
  footerContent: (@Composable () -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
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
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(modifier = Modifier.weight(1f)) {
          title()
        }
        headerAction?.invoke()
      }
      Column(
        modifier = Modifier.fillMaxWidth(),
        content = content,
      )
      footerContent?.invoke()
    }
  }
}

/** Default slot composables for [SfmTimelineCard]. */
object SfmTimelineCardDefaults {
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
  fun Entry(
    dateLabel: String,
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    isLast: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
  ) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Row(
      modifier = modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(
        modifier = Modifier.fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Spacer(modifier = Modifier.height(3.dp))
        Box(
          modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(accentColor),
        )
        if (!isLast) {
          Spacer(modifier = Modifier.height(2.dp))
          Box(
            modifier = Modifier
              .width(2.dp)
              .weight(1f)
              .background(colors.outlineVariant),
          )
        }
      }
      Column(
        modifier = Modifier
          .weight(1f)
          .padding(bottom = if (isLast) 0.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = dateLabel,
          style = typography.labelSmallEmphasized,
          color = accentColor,
        )
        Text(
          text = title,
          style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
          color = LocalContentColor.current,
        )
        if (!detail.isNullOrBlank()) {
          Text(
            text = detail,
            style = typography.bodySmall,
            color = LocalContentColor.current.copy(alpha = 0.78f),
          )
        }
      }
    }
  }
}
