package dev.bongballe.libs.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Offline Android system variable sans-serif; swap this single constant if a bundled font is added.
private val AppFontFamily: FontFamily = FontFamily.SansSerif

private val DisplayLargeBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 57.sp,
  lineHeight = 64.sp,
  letterSpacing = (-0.25).sp,
)
private val DisplayMediumBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 45.sp,
  lineHeight = 52.sp,
  letterSpacing = 0.sp,
)
private val DisplaySmallBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 36.sp,
  lineHeight = 44.sp,
  letterSpacing = 0.sp,
)
private val HeadlineLargeBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 32.sp,
  lineHeight = 40.sp,
  letterSpacing = 0.sp,
)
private val HeadlineMediumBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 28.sp,
  lineHeight = 36.sp,
  letterSpacing = 0.sp,
)
private val HeadlineSmallBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 24.sp,
  lineHeight = 32.sp,
  letterSpacing = 0.sp,
)
private val TitleLargeBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 22.sp,
  lineHeight = 28.sp,
  letterSpacing = 0.sp,
)
private val TitleMediumBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Medium,
  fontSize = 16.sp,
  lineHeight = 24.sp,
  letterSpacing = 0.15.sp,
)
private val TitleSmallBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Medium,
  fontSize = 14.sp,
  lineHeight = 20.sp,
  letterSpacing = 0.1.sp,
)
private val BodyLargeBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 16.sp,
  lineHeight = 24.sp,
  letterSpacing = 0.5.sp,
)
private val BodyMediumBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 14.sp,
  lineHeight = 20.sp,
  letterSpacing = 0.25.sp,
)
private val BodySmallBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Normal,
  fontSize = 12.sp,
  lineHeight = 16.sp,
  letterSpacing = 0.4.sp,
)
private val LabelLargeBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Medium,
  fontSize = 14.sp,
  lineHeight = 20.sp,
  letterSpacing = 0.1.sp,
)
private val LabelMediumBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Medium,
  fontSize = 12.sp,
  lineHeight = 16.sp,
  letterSpacing = 0.5.sp,
)
private val LabelSmallBase = TextStyle(
  fontFamily = AppFontFamily,
  fontWeight = FontWeight.Medium,
  fontSize = 11.sp,
  lineHeight = 16.sp,
  letterSpacing = 0.5.sp,
)

internal val SemanticTypography: Typography =
  Typography(
    displayLarge = DisplayLargeBase,
    displayMedium = DisplayMediumBase,
    displaySmall = DisplaySmallBase,
    headlineLarge = HeadlineLargeBase,
    headlineMedium = HeadlineMediumBase,
    headlineSmall = HeadlineSmallBase,
    titleLarge = TitleLargeBase,
    titleMedium = TitleMediumBase,
    titleSmall = TitleSmallBase,
    bodyLarge = BodyLargeBase,
    bodyMedium = BodyMediumBase,
    bodySmall = BodySmallBase,
    labelLarge = LabelLargeBase,
    labelMedium = LabelMediumBase,
    labelSmall = LabelSmallBase,
    displayLargeEmphasized = DisplayLargeBase.copy(fontWeight = FontWeight.SemiBold),
    displayMediumEmphasized = DisplayMediumBase.copy(fontWeight = FontWeight.SemiBold),
    displaySmallEmphasized = DisplaySmallBase.copy(fontWeight = FontWeight.SemiBold),
    headlineLargeEmphasized = HeadlineLargeBase.copy(fontWeight = FontWeight.SemiBold),
    headlineMediumEmphasized = HeadlineMediumBase.copy(fontWeight = FontWeight.SemiBold),
    headlineSmallEmphasized = HeadlineSmallBase.copy(fontWeight = FontWeight.SemiBold),
    titleLargeEmphasized = TitleLargeBase.copy(fontWeight = FontWeight.SemiBold),
    titleMediumEmphasized = TitleMediumBase.copy(fontWeight = FontWeight.Bold),
    titleSmallEmphasized = TitleSmallBase.copy(fontWeight = FontWeight.Bold),
    bodyLargeEmphasized = BodyLargeBase.copy(fontWeight = FontWeight.Medium),
    bodyMediumEmphasized = BodyMediumBase.copy(fontWeight = FontWeight.Medium),
    bodySmallEmphasized = BodySmallBase.copy(fontWeight = FontWeight.Medium),
    labelLargeEmphasized = LabelLargeBase.copy(fontWeight = FontWeight.Bold),
    labelMediumEmphasized = LabelMediumBase.copy(fontWeight = FontWeight.Bold),
    labelSmallEmphasized = LabelSmallBase.copy(fontWeight = FontWeight.Bold),
  )
