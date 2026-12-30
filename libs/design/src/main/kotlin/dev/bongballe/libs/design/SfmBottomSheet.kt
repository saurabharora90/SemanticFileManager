package dev.bongballe.libs.design

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
private val DefaultEnabledSheetValues = setOf(SheetValue.Hidden, SheetValue.Expanded)

/**
 * Remembers a [SheetState] that starts [SheetValue.Hidden] at runtime so Material 3 animates it
 * straight to [SheetValue.Expanded] (skipping the partially expanded state), while starting
 * [SheetValue.Expanded] in inspection/preview mode.
 */
@ExperimentalMaterial3Api
@Composable
fun rememberSfmBottomSheetState(
  initialValue: SheetValue = if (LocalInspectionMode.current) SheetValue.Expanded else SheetValue.Hidden,
  enabledValues: Set<SheetValue> = DefaultEnabledSheetValues,
  confirmValueChange: (SheetValue) -> Boolean = { true },
): SheetState = rememberBottomSheetState(
  initialValue = initialValue,
  enabledValues = enabledValues,
  confirmValueChange = confirmValueChange,
)

/**
 * Shared modal bottom sheet that animates directly from [SheetValue.Hidden] to
 * [SheetValue.Expanded] at runtime so primary actions stay immediately visible without requiring a
 * second drag gesture, while starting [SheetValue.Expanded] in inspection/preview mode.
 */
@ExperimentalMaterial3Api
@Composable
fun SfmModalBottomSheet(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  sheetState: SheetState = rememberSfmBottomSheetState(),
  content: @Composable ColumnScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  ModalBottomSheet(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
    sheetState = sheetState,
    containerColor = colors.surfaceContainerLow,
    contentColor = colors.onSurface,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    content = content,
  )
}
