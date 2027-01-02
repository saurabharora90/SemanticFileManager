package dev.bongballe.libs.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Shared deadline card with slot-based header eyebrow, top-right action (such as Ignore), title,
 * date badge, source pill, and primary CTA row. Reused across Now and Files insight bottom sheets.
 */
@Composable
fun SfmDeadlineCard(
  title: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  border: BorderStroke? = null,
  eyebrow: (@Composable () -> Unit)? = null,
  headerAction: (@Composable () -> Unit)? = null,
  subtitle: (@Composable () -> Unit)? = null,
  dateBadge: (@Composable () -> Unit)? = null,
  supportingContent: (@Composable () -> Unit)? = null,
  actionContent: (@Composable () -> Unit)? = null,
) {
  val containerColor = MaterialTheme.colorScheme.secondaryContainer
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = containerColor,
    contentColor = contentColorFor(containerColor),
    border = border,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (eyebrow != null || headerAction != null) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(modifier = Modifier.weight(1f)) {
            eyebrow?.invoke()
          }
          headerAction?.invoke()
        }
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          title()
          subtitle?.invoke()
        }
        dateBadge?.invoke()
      }
      supportingContent?.invoke()
      actionContent?.invoke()
    }
  }
}

/** Default slot composables for [SfmDeadlineCard]. */
object SfmDeadlineCardDefaults {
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
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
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
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun DateBadge(
    monthShort: String,
    dayOfMonth: String,
    modifier: Modifier = Modifier,
  ) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Surface(
      modifier = modifier,
      shape = RoundedCornerShape(14.dp),
      color = colors.surface.copy(alpha = 0.72f),
      contentColor = LocalContentColor.current,
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = monthShort,
          style = typography.labelSmallEmphasized,
        )
        Text(
          text = dayOfMonth,
          style = typography.titleMediumEmphasized,
        )
      }
    }
  }

  @Composable
  fun IgnoreAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    TextButton(
      onClick = onClick,
      modifier = modifier,
      colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
      Text(text = "Ignore", style = MaterialTheme.typography.labelLargeEmphasized)
    }
  }

  @Composable
  fun SourceFilePill(
    fileName: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    val colors = MaterialTheme.colorScheme
    Surface(
      modifier = modifier,
      shape = CircleShape,
      color = colors.surface.copy(alpha = 0.6f),
      contentColor = LocalContentColor.current,
    ) {
      Row(
        modifier = Modifier
          .clickable(role = Role.Button, onClick = onClick)
          .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          painter = painterResource(id = iconRes),
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = fileName,
          style = MaterialTheme.typography.labelMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
          painter = painterResource(id = R.drawable.ic_design_open_in_new),
          contentDescription = null,
          modifier = Modifier.size(14.dp),
        )
      }
    }
  }

  @Composable
  fun AddToCalendarButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    val colors = MaterialTheme.colorScheme
    SfmTonalButton(
      onClick = onClick,
      modifier = modifier,
      containerColor = colors.secondary,
      contentColor = colors.onSecondary,
    ) {
      Icon(
        painter = painterResource(id = R.drawable.ic_design_calendar_add),
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "Add to calendar",
        style = MaterialTheme.typography.labelLargeEmphasized,
      )
    }
  }
}
