package dev.bongballe.libs.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Primary pill-shaped Material 3 Expressive button. */
@Composable
fun SfmPrimaryButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  content: @Composable RowScope.() -> Unit,
) {
  Button(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = CircleShape,
    content = content,
  )
}

/** Tonal pill-shaped Material 3 Expressive action button with configurable container roles. */
@Composable
fun SfmTonalButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
  contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
  contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
  content: @Composable RowScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val resolvedContainerColor = rememberLazyAnimatedColor(
    targetValue = if (enabled) containerColor else colors.surfaceContainerHigh,
    animationSpec = motion.fastEffectsSpec(),
  )
  val targetContentColor = if (enabled) contentColor else colors.onSurfaceVariant

  Surface(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = CircleShape,
    color = Color.Transparent,
    contentColor = targetContentColor,
  ) {
    Row(
      modifier = Modifier
        .drawShapedBackground(CircleShape) { resolvedContainerColor.value }
        .padding(contentPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      content = content,
    )
  }
}

/** Outlined pill-shaped Material 3 Expressive button. */
@Composable
fun SfmOutlinedButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  contentColor: Color = MaterialTheme.colorScheme.primary,
  borderColor: Color = contentColor.copy(alpha = 0.65f),
  content: @Composable RowScope.() -> Unit,
) {
  OutlinedButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = CircleShape,
    border = BorderStroke(1.dp, borderColor),
    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
    content = content,
  )
}
