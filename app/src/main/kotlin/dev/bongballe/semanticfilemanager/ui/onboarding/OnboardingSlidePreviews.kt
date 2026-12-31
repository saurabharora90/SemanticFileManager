package dev.bongballe.semanticfilemanager.ui.onboarding

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.libs.design.rememberLazyAnimatedDp
import dev.bongballe.semanticfilemanager.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import dev.bongballe.libs.design.R as DesignR

private const val SLIDE_HOLD_MS = 3200L
private const val SLIDE_RESET_FADE_OUT_MS = 260
private const val SLIDE_RESET_FADE_IN_MS = 220

private const val SEARCH_QUERY = "warranty for espresso machine"
private const val SEARCH_PLACEHOLDER = "Search your files..."
private const val SEARCH_EXCERPT = "\"...24-month limited warranty covers boiler & pump...\""
private const val SEARCH_HIGHLIGHT_WORD = "warranty"
private val SEARCH_HIGHLIGHT_START = SEARCH_EXCERPT.indexOf(SEARCH_HIGHLIGHT_WORD)
private val SEARCH_HIGHLIGHT_END = SEARCH_HIGHLIGHT_START + SEARCH_HIGHLIGHT_WORD.length
private const val SEARCH_CARD1_TRIGGER_CHAR_COUNT = 21

private const val SAMPLE_ID_NUMBER = "ID 4829-1042"
private const val SAMPLE_BANK_ROUTING = "0210-00482"

private const val WATERMARK_REST_ROTATION_DEG = -12f

@Composable
private fun isSlideMotionDisabled(): Boolean {
  if (LocalInspectionMode.current) return true
  val context = LocalContext.current
  return remember(context) {
    Settings.Global.getFloat(
      context.contentResolver,
      Settings.Global.ANIMATOR_DURATION_SCALE,
      1f,
    ) == 0f
  }
}

@Composable
private fun Modifier.stageReplayClickable(
  motionDisabled: Boolean,
  onReplay: () -> Unit,
): Modifier {
  if (motionDisabled) return this
  val interactionSource = remember { MutableInteractionSource() }
  return this
    .clip(MaterialTheme.shapes.extraLarge)
    .clickable(
      interactionSource = interactionSource,
      indication = null,
      onClickLabel = "Replay animation",
      onClick = onReplay,
    )
}

@Composable
internal fun SearchAndOcrPreviewCard(
  isActive: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes
  val motion = MaterialTheme.motionScheme
  val motionDisabled = isSlideMotionDisabled()

  var replayNonce by remember { mutableIntStateOf(0) }
  var isFocused by remember(motionDisabled) { mutableStateOf(motionDisabled) }
  var typedCharCount by remember(motionDisabled) {
    mutableIntStateOf(if (motionDisabled) SEARCH_QUERY.length else 0)
  }

  val stageAlpha = remember { Animatable(1f) }
  val searchIconScale = remember { Animatable(1f) }
  val caretAlpha = remember { Animatable(0f) }
  val card1Progress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val highlightProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val page4BadgeScale = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val card2Progress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val ocrBadgeScale = remember { Animatable(if (motionDisabled) 1f else 0f) }

  LaunchedEffect(isActive, motionDisabled, replayNonce) {
    if (motionDisabled) {
      stageAlpha.snapTo(1f)
      isFocused = true
      typedCharCount = SEARCH_QUERY.length
      caretAlpha.snapTo(0f)
      searchIconScale.snapTo(1f)
      card1Progress.snapTo(1f)
      highlightProgress.snapTo(1f)
      page4BadgeScale.snapTo(1f)
      card2Progress.snapTo(1f)
      ocrBadgeScale.snapTo(1f)
      return@LaunchedEffect
    }

    suspend fun resetToBeatZero() {
      isFocused = false
      typedCharCount = 0
      caretAlpha.snapTo(0f)
      searchIconScale.snapTo(1f)
      card1Progress.snapTo(0f)
      highlightProgress.snapTo(0f)
      page4BadgeScale.snapTo(0f)
      card2Progress.snapTo(0f)
      ocrBadgeScale.snapTo(0f)
    }

    if (!isActive) {
      stageAlpha.snapTo(1f)
      resetToBeatZero()
      return@LaunchedEffect
    }

    var iteration = 0
    while (currentCoroutineContext().isActive) {
      if (iteration > 0) {
        stageAlpha.animateTo(0f, tween(SLIDE_RESET_FADE_OUT_MS))
        resetToBeatZero()
        stageAlpha.animateTo(1f, tween(SLIDE_RESET_FADE_IN_MS))
      } else {
        stageAlpha.snapTo(1f)
        resetToBeatZero()
      }

      delay(180L)
      isFocused = true
      launch {
        searchIconScale.animateTo(1.15f, motion.fastSpatialSpec())
        searchIconScale.animateTo(1f, motion.fastSpatialSpec())
      }
      val caretJob: Job = launch {
        while (currentCoroutineContext().isActive) {
          caretAlpha.snapTo(1f)
          delay(400L)
          caretAlpha.animateTo(0f, tween(120))
          delay(280L)
        }
      }

      try {
        delay(140L)
        for (i in 1..SEARCH_QUERY.length) {
          typedCharCount = i
          if (i == SEARCH_CARD1_TRIGGER_CHAR_COUNT) {
            launch { card1Progress.animateTo(1f, motion.defaultSpatialSpec()) }
          }
          if (i == SEARCH_QUERY.length) {
            launch {
              delay(110L)
              card2Progress.animateTo(1f, motion.defaultSpatialSpec())
            }
          }
          delay(if (SEARCH_QUERY[i - 1] == ' ') 40L else 26L)
        }

        delay(180L)
        launch {
          highlightProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        }
        launch {
          page4BadgeScale.animateTo(1f, motion.fastSpatialSpec())
        }

        delay(150L)
        launch {
          ocrBadgeScale.animateTo(1.07f, motion.fastSpatialSpec())
          ocrBadgeScale.animateTo(1f, motion.fastSpatialSpec())
        }

        delay(360L)
      } finally {
        caretJob.cancel()
      }
      caretAlpha.animateTo(0f, tween(140))

      delay(SLIDE_HOLD_MS)
      iteration++
    }
  }

  val borderColor = rememberLazyAnimatedColor(
    targetValue = if (isFocused) colors.primary else colors.outlineVariant,
    animationSpec = motion.fastEffectsSpec(),
  )
  val borderWidth = rememberLazyAnimatedDp(
    targetValue = if (isFocused) 1.5.dp else 1.dp,
    animationSpec = motion.fastSpatialSpec(),
  )
  val isHighlightActive by remember {
    computedStateOf { highlightProgress.value > 0.35f }
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .stageReplayClickable(motionDisabled = motionDisabled) { replayNonce++ },
    shape = shapes.extraLarge,
    color = colors.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .padding(18.dp)
        .graphicsLayer { alpha = stageAlpha.value },
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .drawWithCache {
            val baseRadius = size.height / 2f
            onDrawWithContent {
              drawContent()
              val strokeWidthPx = borderWidth.value.toPx()
              val halfStroke = strokeWidthPx / 2f
              drawRoundRect(
                color = borderColor.value,
                topLeft = Offset(halfStroke, halfStroke),
                size = Size(size.width - strokeWidthPx, size.height - strokeWidthPx),
                cornerRadius = CornerRadius((baseRadius - halfStroke).coerceAtLeast(0f)),
                style = Stroke(width = strokeWidthPx),
              )
            }
          },
        shape = CircleShape,
        color = colors.surfaceContainerLowest,
      ) {
        Row(
          modifier = Modifier
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_search),
            contentDescription = null,
            tint = if (isFocused) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier
              .size(18.dp)
              .graphicsLayer {
                val s = searchIconScale.value
                scaleX = s
                scaleY = s
              },
          )
          if (typedCharCount == 0 && !isFocused) {
            Text(
              text = SEARCH_PLACEHOLDER,
              style = typography.bodyMedium,
              color = colors.onSurfaceVariant.copy(alpha = 0.65f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          } else {
            Row(
              modifier = Modifier.weight(1f),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = SEARCH_QUERY.take(typedCharCount),
                style = typography.bodyMediumEmphasized,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
              )
              Spacer(modifier = Modifier.width(1.dp))
              Box(
                modifier = Modifier
                  .size(width = 1.5.dp, height = 16.dp)
                  .graphicsLayer { alpha = caretAlpha.value.coerceIn(0f, 1f) }
                  .background(color = colors.primary, shape = CircleShape),
              )
            }
          }
        }
      }

      SearchResultPreviewCard(
        iconRes = R.drawable.ic_onboarding_doc,
        iconTint = colors.primary,
        fileName = "espresso-manual.pdf",
        badgeText = "Page 4",
        badgeContainerColor = colors.primaryContainer,
        badgeContentColor = colors.onPrimaryContainer,
        badgeScaleProvider = { page4BadgeScale.value },
        modifier = Modifier.graphicsLayer {
          val p = card1Progress.value
          alpha = p.coerceIn(0f, 1f)
          translationY = (1f - p) * 14.dp.toPx()
          val s = 0.96f + 0.04f * p
          scaleX = s
          scaleY = s
        },
      ) {
        HighlightedExcerptText(
          isHighlightActive = isHighlightActive,
          highlightProgressProvider = { highlightProgress.value },
        )
      }

      SearchResultPreviewCard(
        iconRes = R.drawable.ic_onboarding_image,
        iconTint = colors.tertiary,
        fileName = "IMG_receipt_scan.jpg",
        badgeText = "Photo",
        badgeContainerColor = colors.tertiaryContainer,
        badgeContentColor = colors.onTertiaryContainer,
        badgeScaleProvider = { ocrBadgeScale.value },
        modifier = Modifier.graphicsLayer {
          val p = card2Progress.value
          alpha = p.coerceIn(0f, 1f)
          translationY = (1f - p) * 14.dp.toPx()
          val s = 0.96f + 0.04f * p
          scaleX = s
          scaleY = s
        },
      ) {
        Text(
          text = "Text found in photo · Downloads",
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun HighlightedExcerptText(
  isHighlightActive: Boolean,
  highlightProgressProvider: () -> Float,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val highlightBg = colors.primaryContainer
  val highlightTextColor = colors.onPrimaryContainer
  var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

  val excerptText = remember(isHighlightActive, highlightTextColor) {
    buildAnnotatedString {
      append(SEARCH_EXCERPT.substring(0, SEARCH_HIGHLIGHT_START))
      if (isHighlightActive) {
        withStyle(
          SpanStyle(
            color = highlightTextColor,
            fontWeight = FontWeight.SemiBold,
          ),
        ) {
          append(SEARCH_HIGHLIGHT_WORD)
        }
      } else {
        append(SEARCH_HIGHLIGHT_WORD)
      }
      append(SEARCH_EXCERPT.substring(SEARCH_HIGHLIGHT_END))
    }
  }

  Text(
    text = excerptText,
    style = typography.bodySmall,
    color = colors.onSurfaceVariant,
    onTextLayout = { layoutResult = it },
    modifier = Modifier.drawBehind {
      val layout = layoutResult ?: return@drawBehind
      val progress = highlightProgressProvider().coerceIn(0f, 1f)
      if (progress <= 0.005f) return@drawBehind

      val firstLine = layout.getLineForOffset(SEARCH_HIGHLIGHT_START)
      val lastLine = layout.getLineForOffset((SEARCH_HIGHLIGHT_END - 1).coerceAtLeast(SEARCH_HIGHLIGHT_START))
      val hPad = 2.dp.toPx()
      val vPad = 1.dp.toPx()
      val radius = CornerRadius(3.dp.toPx())

      for (line in firstLine..lastLine) {
        val lineStart = maxOf(SEARCH_HIGHLIGHT_START, layout.getLineStart(line))
        val lineEnd = minOf(SEARCH_HIGHLIGHT_END, layout.getLineEnd(line, visibleEnd = true))
        val startBox = layout.getBoundingBox(lineStart)
        val endBox = layout.getBoundingBox((lineEnd - 1).coerceAtLeast(lineStart))
        val left = minOf(startBox.left, endBox.left) - hPad
        val right = maxOf(startBox.right, endBox.right) + hPad
        val top = layout.getLineTop(line) + vPad
        val bottom = layout.getLineBottom(line) - vPad
        val drawWidth = (right - left).coerceAtLeast(0f) * progress
        val topLeftX = if (layoutDirection == LayoutDirection.Rtl) right - drawWidth else left
        drawRoundRect(
          color = highlightBg,
          topLeft = Offset(topLeftX, top),
          size = Size(drawWidth, (bottom - top).coerceAtLeast(0f)),
          cornerRadius = radius,
        )
      }
    },
  )
}

@Composable
private fun SearchResultPreviewCard(
  iconRes: Int,
  iconTint: Color,
  fileName: String,
  badgeText: String,
  badgeContainerColor: Color,
  badgeContentColor: Color,
  badgeScaleProvider: () -> Float,
  modifier: Modifier = Modifier,
  excerpt: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.largeIncreased,
    color = colors.surfaceContainerLowest,
    border = BorderStroke(1.dp, colors.surfaceContainerHigh),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = fileName,
            style = typography.titleSmallEmphasized,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
          shape = CircleShape,
          color = badgeContainerColor,
          contentColor = badgeContentColor,
          modifier = Modifier.graphicsLayer {
            val s = badgeScaleProvider()
            alpha = s.coerceIn(0f, 1f)
            scaleX = s
            scaleY = s
          },
        ) {
          Text(
            text = badgeText,
            style = typography.labelSmallEmphasized,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
          )
        }
      }
      excerpt()
    }
  }
}

@Composable
internal fun ShareCleanPreviewCard(
  isActive: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes
  val motion = MaterialTheme.motionScheme
  val motionDisabled = isSlideMotionDisabled()

  var replayNonce by remember { mutableIntStateOf(0) }
  val stageAlpha = remember { Animatable(1f) }
  val detectHighlightAlpha = remember { Animatable(0f) }
  val row1BarProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val row2BarProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val stampProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val shieldScale = remember { Animatable(1f) }
  val verifiedPillProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }

  LaunchedEffect(isActive, motionDisabled, replayNonce) {
    if (motionDisabled) {
      stageAlpha.snapTo(1f)
      detectHighlightAlpha.snapTo(0f)
      row1BarProgress.snapTo(1f)
      row2BarProgress.snapTo(1f)
      stampProgress.snapTo(1f)
      shieldScale.snapTo(1f)
      verifiedPillProgress.snapTo(1f)
      return@LaunchedEffect
    }

    suspend fun resetToBeatZero() {
      detectHighlightAlpha.snapTo(0f)
      row1BarProgress.snapTo(0f)
      row2BarProgress.snapTo(0f)
      stampProgress.snapTo(0f)
      shieldScale.snapTo(1f)
      verifiedPillProgress.snapTo(0f)
    }

    if (!isActive) {
      stageAlpha.snapTo(1f)
      resetToBeatZero()
      return@LaunchedEffect
    }

    var iteration = 0
    while (currentCoroutineContext().isActive) {
      if (iteration > 0) {
        stageAlpha.animateTo(0f, tween(SLIDE_RESET_FADE_OUT_MS))
        resetToBeatZero()
        stageAlpha.animateTo(1f, tween(SLIDE_RESET_FADE_IN_MS))
      } else {
        stageAlpha.snapTo(1f)
        resetToBeatZero()
      }

      delay(420L)
      detectHighlightAlpha.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
      delay(260L)

      launch { row1BarProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
      delay(170L)
      row2BarProgress.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
      detectHighlightAlpha.snapTo(0f)

      delay(80L)
      launch {
        stampProgress.animateTo(1f, spring(dampingRatio = 0.58f, stiffness = 420f))
      }

      delay(220L)
      launch {
        shieldScale.animateTo(1.2f, motion.fastSpatialSpec())
        shieldScale.animateTo(1f, motion.fastSpatialSpec())
      }
      launch {
        verifiedPillProgress.animateTo(1f, motion.defaultSpatialSpec())
      }

      delay(SLIDE_HOLD_MS)
      iteration++
    }
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .stageReplayClickable(motionDisabled = motionDisabled) { replayNonce++ },
    shape = shapes.extraLarge,
    color = colors.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .padding(18.dp)
        .graphicsLayer { alpha = stageAlpha.value },
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shapes.largeIncreased,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.surfaceContainerHigh),
        shadowElevation = 1.dp,
      ) {
        Box(
          modifier = Modifier.fillMaxWidth(),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Pay Stub · March 2026",
                style = typography.titleSmallEmphasized,
                color = colors.onSurface,
              )
              Icon(
                painter = painterResource(id = R.drawable.ic_onboarding_redact),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier
                  .size(18.dp)
                  .graphicsLayer {
                    val s = shieldScale.value
                    scaleX = s
                    scaleY = s
                  },
              )
            }
            RedactedPreviewRow(
              label = "ID / Tax number",
              sensitiveValue = SAMPLE_ID_NUMBER,
              minBarWidth = 96.dp,
              detectAlphaProvider = { detectHighlightAlpha.value },
              barProgressProvider = { row1BarProgress.value },
            )
            RedactedPreviewRow(
              label = "Bank Routing",
              sensitiveValue = SAMPLE_BANK_ROUTING,
              minBarWidth = 80.dp,
              detectAlphaProvider = { detectHighlightAlpha.value },
              barProgressProvider = { row2BarProgress.value },
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Gross Pay",
                style = typography.bodySmall,
                color = colors.onSurfaceVariant,
              )
              Text(
                text = "4,850.00",
                style = typography.labelLargeEmphasized,
                color = colors.onSurface,
              )
            }
          }

          Surface(
            modifier = Modifier.graphicsLayer {
              val p = stampProgress.value
              alpha = p.coerceIn(0f, 1f)
              val s = 1.38f - 0.38f * p
              scaleX = s
              scaleY = s
              rotationZ = WATERMARK_REST_ROTATION_DEG - 3f * (1f - p)
            },
            shape = shapes.small,
            color = colors.surfaceContainerLowest.copy(alpha = 0f),
            border = BorderStroke(1.dp, colors.tertiary.copy(alpha = 0.28f)),
          ) {
            Text(
              text = "LANDLORD COPY",
              style = typography.labelSmallEmphasized,
              color = colors.tertiary.copy(alpha = 0.34f),
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
      }

      Surface(
        shape = CircleShape,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        modifier = Modifier.graphicsLayer {
          val p = verifiedPillProgress.value
          alpha = p.coerceIn(0f, 1f)
          translationY = (1f - p) * 10.dp.toPx()
          val s = 0.94f + 0.06f * p
          scaleX = s
          scaleY = s
        },
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            painter = painterResource(id = DesignR.drawable.ic_design_check),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "Hidden info removed",
            style = typography.labelMediumEmphasized,
          )
        }
      }
    }
  }
}

@Composable
private fun RedactedPreviewRow(
  label: String,
  sensitiveValue: String,
  minBarWidth: Dp,
  detectAlphaProvider: () -> Float,
  barProgressProvider: () -> Float,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val detectFillColor = colors.tertiaryContainer
  val detectStrokeColor = colors.tertiary
  val redactBarColor = colors.onSurface

  val isFullyRedacted by remember(barProgressProvider) {
    computedStateOf { barProgressProvider() >= 0.98f }
  }
  val semanticsModifier = if (isFullyRedacted) {
    Modifier.clearAndSetSemantics { contentDescription = "Redacted" }
  } else {
    Modifier
  }

  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      style = typography.bodySmall,
      color = colors.onSurfaceVariant,
    )
    Box(
      modifier = Modifier
        .widthIn(min = minBarWidth)
        .heightIn(min = 18.dp)
        .then(semanticsModifier)
        .drawWithCache {
          val corner = CornerRadius(4.dp.toPx())
          val detectStroke = Stroke(width = 1.dp.toPx())
          onDrawWithContent {
            val detectAlpha = detectAlphaProvider().coerceIn(0f, 1f)
            if (detectAlpha > 0.01f) {
              drawRoundRect(
                color = detectFillColor.copy(alpha = 0.7f * detectAlpha),
                cornerRadius = corner,
              )
              drawRoundRect(
                color = detectStrokeColor.copy(alpha = 0.7f * detectAlpha),
                cornerRadius = corner,
                style = detectStroke,
              )
            }

            val barProgress = barProgressProvider().coerceIn(0f, 1f)
            if (barProgress < 0.98f) {
              drawContent()
            }

            if (barProgress > 0.005f) {
              val barWidth = size.width * barProgress
              val topLeftX = if (layoutDirection == LayoutDirection.Rtl) size.width - barWidth else 0f
              drawRoundRect(
                color = redactBarColor,
                topLeft = Offset(topLeftX, 0f),
                size = Size(barWidth, size.height),
                cornerRadius = corner,
              )
            }
          }
        },
      contentAlignment = Alignment.CenterEnd,
    ) {
      Text(
        text = sensitiveValue,
        style = typography.labelMedium,
        color = colors.onSurface,
        maxLines = 1,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
    }
  }
}

@Composable
internal fun LivingDossiersPreviewCard(
  isActive: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes
  val motion = MaterialTheme.motionScheme
  val motionDisabled = isSlideMotionDisabled()

  var replayNonce by remember { mutableIntStateOf(0) }
  var fileCount by remember(motionDisabled) {
    mutableIntStateOf(if (motionDisabled) 5 else 1)
  }

  val stageAlpha = remember { Animatable(1f) }
  val pill0Pulse = remember { Animatable(0f) }
  val pill1Pulse = remember { Animatable(0f) }
  val pill2Pulse = remember { Animatable(0f) }
  val leftLineProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val centerLineProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val rightLineProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val arrowHeadProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val dossierProgress = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val fileListAlpha = remember { Animatable(if (motionDisabled) 1f else 0f) }
  val footerAlpha = remember { Animatable(if (motionDisabled) 1f else 0.45f) }

  LaunchedEffect(isActive, motionDisabled, replayNonce) {
    if (motionDisabled) {
      stageAlpha.snapTo(1f)
      pill0Pulse.snapTo(0f)
      pill1Pulse.snapTo(0f)
      pill2Pulse.snapTo(0f)
      leftLineProgress.snapTo(1f)
      centerLineProgress.snapTo(1f)
      rightLineProgress.snapTo(1f)
      arrowHeadProgress.snapTo(1f)
      dossierProgress.snapTo(1f)
      fileCount = 5
      fileListAlpha.snapTo(1f)
      footerAlpha.snapTo(1f)
      return@LaunchedEffect
    }

    suspend fun resetToBeatZero() {
      pill0Pulse.snapTo(0f)
      pill1Pulse.snapTo(0f)
      pill2Pulse.snapTo(0f)
      leftLineProgress.snapTo(0f)
      centerLineProgress.snapTo(0f)
      rightLineProgress.snapTo(0f)
      arrowHeadProgress.snapTo(0f)
      dossierProgress.snapTo(0f)
      fileCount = 1
      fileListAlpha.snapTo(0f)
      footerAlpha.snapTo(0.45f)
    }

    suspend fun pulsePill(animatable: Animatable<Float, *>) {
      animatable.animateTo(1f, tween(130, easing = FastOutSlowInEasing))
      animatable.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
    }

    if (!isActive) {
      stageAlpha.snapTo(1f)
      resetToBeatZero()
      return@LaunchedEffect
    }

    var iteration = 0
    while (currentCoroutineContext().isActive) {
      if (iteration > 0) {
        stageAlpha.animateTo(0f, tween(SLIDE_RESET_FADE_OUT_MS))
        resetToBeatZero()
        stageAlpha.animateTo(1f, tween(SLIDE_RESET_FADE_IN_MS))
      } else {
        stageAlpha.snapTo(1f)
        resetToBeatZero()
      }

      delay(260L)
      launch { pulsePill(pill0Pulse) }
      launch { leftLineProgress.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }

      delay(100L)
      launch { pulsePill(pill1Pulse) }
      launch { centerLineProgress.animateTo(1f, tween(460, easing = FastOutSlowInEasing)) }

      delay(100L)
      launch { pulsePill(pill2Pulse) }
      launch { rightLineProgress.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }

      delay(460L)
      arrowHeadProgress.animateTo(1f, tween(180, easing = FastOutSlowInEasing))

      delay(60L)
      launch { dossierProgress.animateTo(1f, motion.defaultSpatialSpec()) }

      delay(100L)
      fileCount = 3
      launch { fileListAlpha.animateTo(1f, tween(260, easing = FastOutSlowInEasing)) }

      delay(160L)
      fileCount = 5

      delay(120L)
      launch { footerAlpha.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }

      delay(SLIDE_HOLD_MS)
      iteration++
    }
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .stageReplayClickable(motionDisabled = motionDisabled) { replayNonce++ },
    shape = shapes.extraLarge,
    color = colors.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .padding(18.dp)
        .graphicsLayer { alpha = stageAlpha.value },
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      ) {
        SourceFolderPill(label = "WhatsApp", pulseProvider = { pill0Pulse.value })
        SourceFolderPill(label = "Downloads", pulseProvider = { pill1Pulse.value })
        SourceFolderPill(label = "Screenshots", pulseProvider = { pill2Pulse.value })
      }

      ConvergingArrows(
        arrowColor = colors.primary,
        trackColor = colors.outlineVariant.copy(alpha = 0.35f),
        leftProgressProvider = { leftLineProgress.value },
        centerProgressProvider = { centerLineProgress.value },
        rightProgressProvider = { rightLineProgress.value },
        arrowHeadProgressProvider = { arrowHeadProgress.value },
        modifier = Modifier
          .fillMaxWidth(0.75f)
          .height(38.dp),
      )

      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .graphicsLayer {
            val p = dossierProgress.value
            alpha = p.coerceIn(0f, 1f)
            translationY = (1f - p) * (-8.dp.toPx())
            val s = 0.93f + 0.07f * p
            scaleX = s
            scaleY = s
          },
        shape = shapes.largeIncreased,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                painter = painterResource(id = R.drawable.ic_folder),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = "Home & Lease",
                style = typography.titleSmallEmphasized,
              )
            }
            Surface(
              shape = CircleShape,
              color = colors.surfaceContainerLowest,
              contentColor = colors.onPrimaryContainer,
            ) {
              Box(
                modifier = Modifier
                  .widthIn(min = 58.dp)
                  .padding(horizontal = 10.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
              ) {
                AnimatedContent(
                  targetState = fileCount,
                  transitionSpec = {
                    (
                      slideInVertically(motion.fastSpatialSpec()) { it / 2 } +
                        fadeIn(motion.fastEffectsSpec())
                      ) togetherWith (
                      slideOutVertically(motion.fastSpatialSpec()) { -it / 2 } +
                        fadeOut(motion.fastEffectsSpec())
                      )
                  },
                  label = "dossierFileCount",
                ) { count ->
                  Text(
                    text = if (count == 1) "1 file" else "$count files",
                    style = typography.labelSmallEmphasized,
                    maxLines = 1,
                  )
                }
              }
            }
          }
          Text(
            text = "lease-signed.pdf · deposit-receipt.jpg · renter-policy.pdf + 2 more",
            style = typography.bodySmall,
            color = colors.onPrimaryContainer,
            modifier = Modifier.graphicsLayer { alpha = fileListAlpha.value.coerceIn(0f, 1f) },
          )
        }
      }

      Text(
        text = "Nothing gets moved on your phone",
        style = typography.bodySmall,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.graphicsLayer { alpha = footerAlpha.value.coerceIn(0f, 1f) },
      )
    }
  }
}

@Composable
private fun ConvergingArrows(
  arrowColor: Color,
  trackColor: Color,
  leftProgressProvider: () -> Float,
  centerProgressProvider: () -> Float,
  rightProgressProvider: () -> Float,
  arrowHeadProgressProvider: () -> Float,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .semantics { contentDescription = "Sources grouped into collection" }
      .drawWithCache {
        val strokeWidth = 2.dp.toPx()
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val centerX = size.width / 2f
        val topY = 2.dp.toPx()
        val bottomY = size.height - 2.dp.toPx()
        val leftX = size.width * 0.14f
        val rightX = size.width * 0.86f
        val headSize = 5.5.dp.toPx()
        val haloRadius = 5.5.dp.toPx()
        val sparkRadius = 3.dp.toPx()

        val leftPath = Path().apply {
          moveTo(leftX, topY)
          cubicTo(leftX, size.height * 0.62f, centerX, size.height * 0.44f, centerX, bottomY)
        }
        val centerPath = Path().apply {
          moveTo(centerX, topY)
          lineTo(centerX, bottomY)
        }
        val rightPath = Path().apply {
          moveTo(rightX, topY)
          cubicTo(rightX, size.height * 0.62f, centerX, size.height * 0.44f, centerX, bottomY)
        }
        val leftMeasure = PathMeasure().apply { setPath(leftPath, forceClosed = false) }
        val centerMeasure = PathMeasure().apply { setPath(centerPath, forceClosed = false) }
        val rightMeasure = PathMeasure().apply { setPath(rightPath, forceClosed = false) }
        val segmentPath = Path()

        onDrawBehind {
          drawPath(leftPath, color = trackColor, style = stroke)
          drawPath(centerPath, color = trackColor, style = stroke)
          drawPath(rightPath, color = trackColor, style = stroke)

          fun drawActiveSegment(measure: PathMeasure, rawProgress: Float) {
            val progress = rawProgress.coerceIn(0f, 1f)
            if (progress <= 0.005f) return
            val targetDistance = measure.length * progress
            segmentPath.rewind()
            measure.getSegment(0f, targetDistance, segmentPath, startWithMoveTo = true)
            drawPath(segmentPath, color = arrowColor, style = stroke)
            if (progress in 0.02f..0.98f) {
              val tip = measure.getPosition(targetDistance)
              if (tip.isSpecified) {
                drawCircle(color = arrowColor.copy(alpha = 0.22f), radius = haloRadius, center = tip)
                drawCircle(color = arrowColor, radius = sparkRadius, center = tip)
              }
            }
          }

          drawActiveSegment(leftMeasure, leftProgressProvider())
          drawActiveSegment(centerMeasure, centerProgressProvider())
          drawActiveSegment(rightMeasure, rightProgressProvider())

          val headProgress = arrowHeadProgressProvider().coerceIn(0f, 1f)
          if (headProgress > 0.01f) {
            val dx = headSize * headProgress
            val dy = headSize * headProgress
            drawLine(
              color = arrowColor,
              start = Offset(centerX, bottomY),
              end = Offset(centerX - dx, bottomY - dy),
              strokeWidth = strokeWidth,
              cap = StrokeCap.Round,
            )
            drawLine(
              color = arrowColor,
              start = Offset(centerX, bottomY),
              end = Offset(centerX + dx, bottomY - dy),
              strokeWidth = strokeWidth,
              cap = StrokeCap.Round,
            )
          }
        }
      },
  )
}

@Composable
private fun SourceFolderPill(
  label: String,
  pulseProvider: () -> Float,
) {
  val colors = MaterialTheme.colorScheme
  val primaryColor = colors.primary
  val tintColor = colors.primaryContainer

  Surface(
    shape = CircleShape,
    color = colors.surfaceContainerLowest,
    border = BorderStroke(1.dp, colors.surfaceContainerHigh),
    modifier = Modifier
      .graphicsLayer {
        val s = 1f + 0.05f * pulseProvider()
        scaleX = s
        scaleY = s
      }
      .drawWithCache {
        val radius = CornerRadius(size.height / 2f)
        val pulseStroke = Stroke(width = 1.5.dp.toPx())
        onDrawWithContent {
          drawContent()
          val pulse = pulseProvider().coerceIn(0f, 1f)
          if (pulse > 0.01f) {
            drawRoundRect(
              color = tintColor.copy(alpha = 0.28f * pulse),
              cornerRadius = radius,
            )
            drawRoundRect(
              color = primaryColor.copy(alpha = pulse),
              cornerRadius = radius,
              style = pulseStroke,
            )
          }
        }
      },
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMediumEmphasized,
      color = colors.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
  }
}
