package dev.bongballe.libs.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Shared duplicate group card with slot-based header, top-right Ignore action, member rows,
 * optional animated footer notice (such as all-copies Trash warning), and optional inline action CTA.
 */
@Composable
fun SfmDuplicateGroupCard(
  title: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
  contentColor: Color = contentColorFor(containerColor),
  border: BorderStroke? = null,
  rationale: (@Composable () -> Unit)? = null,
  headerAction: (@Composable () -> Unit)? = null,
  footerNotice: (@Composable () -> Unit)? = null,
  actionContent: (@Composable () -> Unit)? = null,
  membersContent: @Composable ColumnScope.() -> Unit,
) {
  val motion = MaterialTheme.motionScheme
  val cachedFooterNotice = remember { SlotCache<(@Composable () -> Unit)?>(null) }
  if (footerNotice != null) {
    cachedFooterNotice.value = footerNotice
  }
  val latestFooterNotice by rememberUpdatedState(footerNotice)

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
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          title()
          rationale?.invoke()
        }
        headerAction?.invoke()
      }
      Column(modifier = Modifier.fillMaxWidth()) {
        Column(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          content = membersContent,
        )
        AnimatedVisibility(
          visible = footerNotice != null,
          enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
          exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
          label = "duplicateCardFooterNotice",
        ) {
          val activeNotice = cachedFooterNotice.value
          if (activeNotice != null) {
            Box(modifier = Modifier.padding(top = 10.dp)) {
              activeNotice()
            }
          }
          DisposableEffect(Unit) {
            onDispose {
              if (latestFooterNotice == null) {
                cachedFooterNotice.value = null
              }
            }
          }
        }
      }
      actionContent?.invoke()
    }
  }
}

private class SlotCache<T>(var value: T)

/** Default slot composables for [SfmDuplicateGroupCard]. */
object SfmDuplicateGroupCardDefaults {
  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.titleMediumEmphasized,
      modifier = modifier,
    )
  }

  @Composable
  fun Rationale(
    text: String,
    modifier: Modifier = Modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = modifier,
    )
  }

  @Composable
  fun IgnoreAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String = "Ignore",
  ) {
    TextButton(
      onClick = onClick,
      enabled = enabled,
      modifier = modifier,
    ) {
      Text(text = label, style = MaterialTheme.typography.labelLargeEmphasized)
    }
  }

  @Composable
  fun MemberRow(
    displayName: String,
    metaText: String,
    isSelectedForTrash: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keepBadgeLabel: String = "Keep",
    leadingContent: (@Composable () -> Unit)? = null,
  ) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val motion = MaterialTheme.motionScheme
    val isKept = !isSelectedForTrash
    val containerColor = if (isKept) colors.secondaryContainer else colors.surfaceContainerHigh
    val contentColor = if (isKept) colors.onSecondaryContainer else colors.onSurface
    val borderColor by animateColorAsState(
      targetValue = if (isKept) colors.secondary.copy(alpha = 0.55f) else Color.Transparent,
      animationSpec = motion.fastEffectsSpec(),
      label = "duplicateMemberBorderColor",
    )

    SfmListItemCard(
      modifier = modifier,
      onClick = if (enabled) onToggle else null,
      shape = RoundedCornerShape(16.dp),
      containerColor = containerColor,
      contentColor = contentColor,
      border = BorderStroke(1.dp, borderColor),
      contentPadding = PaddingValues(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
      minHeight = 60.dp,
      leadingContent = leadingContent,
      headlineContent = {
        SfmFileRowDefaults.Title(text = displayName)
      },
      supportingContent = {
        SfmFileRowDefaults.Subtitle(text = metaText)
      },
      trailingContent = {
        Row(verticalAlignment = Alignment.CenterVertically) {
          SfmFileRowDefaults.OpenAction(
            displayName = displayName,
            onClick = onOpen,
          )
          AnimatedContent(
            targetState = isKept,
            contentAlignment = Alignment.Center,
            transitionSpec = {
              (
                fadeIn(motion.fastEffectsSpec()) +
                  scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f)
                ) togetherWith (
                fadeOut(motion.fastEffectsSpec()) +
                  scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f)
                )
            },
            label = "duplicateMemberActionToggle",
          ) { kept ->
            if (kept) {
              Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
              ) {
                SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
                  Text(text = keepBadgeLabel, style = typography.labelSmallEmphasized)
                }
              }
            } else {
              Checkbox(
                checked = true,
                enabled = enabled,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                  checkedColor = colors.tertiary,
                  checkmarkColor = colors.onTertiary,
                ),
              )
            }
          }
        }
      },
    )
  }

  @Composable
  fun AllCopiesTrashNotice(
    modifier: Modifier = Modifier,
    text: String = "All copies will move to Trash (always undoable)",
  ) {
    val colors = MaterialTheme.colorScheme
    Surface(
      modifier = modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.medium,
      color = colors.tertiaryContainer.copy(alpha = 0.72f),
      contentColor = colors.onTertiaryContainer,
    ) {
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmallEmphasized,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      )
    }
  }
}
