package dev.bongballe.libs.design

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Shared modal bottom sheet that opens directly at [SheetValue.Expanded] so primary actions
 * stay immediately visible without requiring a second drag gesture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SfmModalBottomSheet(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  val enabledValues = remember { setOf(SheetValue.Hidden, SheetValue.Expanded) }
  val sheetState = rememberBottomSheetState(
    initialValue = SheetValue.Expanded,
    enabledValues = enabledValues,
  )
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
