package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Horizontal pill chip row using shared design spacing and padding defaults. */
@Composable
fun SfmChipRow(
  modifier: Modifier = Modifier,
  listState: LazyListState = rememberLazyListState(),
  contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
  horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(6.dp),
  content: LazyListScope.() -> Unit,
) {
  LazyRow(
    modifier = modifier,
    state = listState,
    contentPadding = contentPadding,
    horizontalArrangement = horizontalArrangement,
    content = content,
  )
}

/** Pill filter chip with optional leading slot and companion default label composable. */
@Composable
fun SfmFilterChip(
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  showSelectedIcon: Boolean = true,
  leadingContent: (@Composable () -> Unit)? = null,
  label: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    onClick = onClick,
    modifier = modifier,
    shape = CircleShape,
    color = if (selected) colors.onSurface else colors.surfaceContainerHigh,
    contentColor = if (selected) colors.surface else colors.onSurface,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      when {
        leadingContent != null -> leadingContent()
        selected && showSelectedIcon -> Icon(
          painter = painterResource(id = R.drawable.ic_design_check),
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
      }
      label()
    }
  }
}

/** Default slot composables for [SfmFilterChip]. */
class SfmFilterChip private constructor() {
  companion object {
    @Composable
    fun Label(
      text: String,
      selected: Boolean,
      modifier: Modifier = Modifier,
    ) {
      val typography = MaterialTheme.typography
      Text(
        text = text,
        style = if (selected) typography.labelLargeEmphasized else typography.labelLarge,
        maxLines = 1,
        modifier = modifier,
      )
    }
  }
}
