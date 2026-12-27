package dev.bongballe.libs.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Warm sage, cream, and terracotta palette aligned with the V1 Material 3 Expressive mockups.
// All raw color tokens stay private so screens consume only MaterialTheme.colorScheme roles.

private val SagePrimary = Color(0xFF2D5A3D)
private val SageOnPrimary = Color(0xFFFFFFFF)
private val SagePrimaryContainer = Color(0xFFD8EAD9)
private val SageOnPrimaryContainer = Color(0xFF1B432A)
private val SageInversePrimary = Color(0xFF9CD3A9)
private val SagePrimaryFixedDim = Color(0xFFB4D6B8)
private val SageOnPrimaryFixed = Color(0xFF0B2915)

private val OliveSecondary = Color(0xFF526354)
private val OliveOnSecondary = Color(0xFFFFFFFF)
private val OliveSecondaryContainer = Color(0xFFDCE5D7)
private val OliveOnSecondaryContainer = Color(0xFF293B2D)
private val OliveSecondaryFixedDim = Color(0xFFC0CCBA)
private val OliveOnSecondaryFixed = Color(0xFF162318)

private val TerracottaTertiary = Color(0xFF9E4B33)
private val TerracottaOnTertiary = Color(0xFFFFFFFF)
private val TerracottaTertiaryContainer = Color(0xFFFBE0D4)
private val TerracottaOnTertiaryContainer = Color(0xFF652816)
private val TerracottaTertiaryFixedDim = Color(0xFFF2C0AA)
private val TerracottaOnTertiaryFixed = Color(0xFF381207)

private val CoralError = Color(0xFFB33A2B)
private val CoralOnError = Color(0xFFFFFFFF)
private val CoralErrorContainer = Color(0xFFFCE2DC)
private val CoralOnErrorContainer = Color(0xFF751F15)

private val CreamSurface = Color(0xFFF9F8F3)
private val InkOnSurface = Color(0xFF1A1C19)
private val StoneSurfaceVariant = Color(0xFFE4E2D8)
private val OliveOnSurfaceVariant = Color(0xFF454841)
private val SandSurfaceDim = Color(0xFFDCD6C8)

private val WhiteContainerLowest = Color(0xFFFFFFFF)
private val LinenContainerLow = Color(0xFFF3EFE6)
private val SandContainer = Color(0xFFEDE8DC)
private val OatContainerHigh = Color(0xFFE6E0D2)
private val StoneContainerHighest = Color(0xFFDFD9C9)

private val MossOutline = Color(0xFF75786F)
private val WarmOutlineVariant = Color(0xFFC8C6BC)
private val PureScrim = Color(0xFF000000)
private val PineInverseSurface = Color(0xFF2A2F2A)
private val ParchmentInverseOnSurface = Color(0xFFF2F0E9)

internal val SemanticLightColorScheme: ColorScheme =
  lightColorScheme(
    primary = SagePrimary,
    onPrimary = SageOnPrimary,
    primaryContainer = SagePrimaryContainer,
    onPrimaryContainer = SageOnPrimaryContainer,
    inversePrimary = SageInversePrimary,
    secondary = OliveSecondary,
    onSecondary = OliveOnSecondary,
    secondaryContainer = OliveSecondaryContainer,
    onSecondaryContainer = OliveOnSecondaryContainer,
    tertiary = TerracottaTertiary,
    onTertiary = TerracottaOnTertiary,
    tertiaryContainer = TerracottaTertiaryContainer,
    onTertiaryContainer = TerracottaOnTertiaryContainer,
    background = CreamSurface,
    onBackground = InkOnSurface,
    surface = CreamSurface,
    onSurface = InkOnSurface,
    surfaceVariant = StoneSurfaceVariant,
    onSurfaceVariant = OliveOnSurfaceVariant,
    surfaceTint = SagePrimary,
    inverseSurface = PineInverseSurface,
    inverseOnSurface = ParchmentInverseOnSurface,
    error = CoralError,
    onError = CoralOnError,
    errorContainer = CoralErrorContainer,
    onErrorContainer = CoralOnErrorContainer,
    outline = MossOutline,
    outlineVariant = WarmOutlineVariant,
    scrim = PureScrim,
    surfaceBright = CreamSurface,
    surfaceDim = SandSurfaceDim,
    surfaceContainerLowest = WhiteContainerLowest,
    surfaceContainerLow = LinenContainerLow,
    surfaceContainer = SandContainer,
    surfaceContainerHigh = OatContainerHigh,
    surfaceContainerHighest = StoneContainerHighest,
    primaryFixed = SagePrimaryContainer,
    primaryFixedDim = SagePrimaryFixedDim,
    onPrimaryFixed = SageOnPrimaryFixed,
    onPrimaryFixedVariant = SageOnPrimaryContainer,
    secondaryFixed = OliveSecondaryContainer,
    secondaryFixedDim = OliveSecondaryFixedDim,
    onSecondaryFixed = OliveOnSecondaryFixed,
    onSecondaryFixedVariant = OliveOnSecondaryContainer,
    tertiaryFixed = TerracottaTertiaryContainer,
    tertiaryFixedDim = TerracottaTertiaryFixedDim,
    onTertiaryFixed = TerracottaOnTertiaryFixed,
    onTertiaryFixedVariant = TerracottaOnTertiaryContainer,
  )
