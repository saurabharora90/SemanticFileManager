package dev.bongballe.libs.theme

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertWithMessage
import kotlin.math.pow
import org.junit.Test

class ColorContrastTest {

  private val scheme = SemanticLightColorScheme

  @Test
  fun foregroundPairs_meetWcagAaContrast() {
    val pairs = listOf(
      RolePair("primary / onPrimary", scheme.primary, scheme.onPrimary),
      RolePair("secondary / onSecondary", scheme.secondary, scheme.onSecondary),
      RolePair("tertiary / onTertiary", scheme.tertiary, scheme.onTertiary),
      RolePair("error / onError", scheme.error, scheme.onError),
      RolePair("surface / onSurface", scheme.surface, scheme.onSurface),
      RolePair("surface / onSurfaceVariant", scheme.surface, scheme.onSurfaceVariant),
      RolePair("surfaceContainerLow / onSurface", scheme.surfaceContainerLow, scheme.onSurface),
      RolePair("surfaceContainerLow / onSurfaceVariant", scheme.surfaceContainerLow, scheme.onSurfaceVariant),
      RolePair("surfaceContainer / onSurface", scheme.surfaceContainer, scheme.onSurface),
      RolePair("surfaceContainer / onSurfaceVariant", scheme.surfaceContainer, scheme.onSurfaceVariant),
      RolePair("surfaceContainerHigh / onSurface", scheme.surfaceContainerHigh, scheme.onSurface),
      RolePair("surfaceContainerHigh / onSurfaceVariant", scheme.surfaceContainerHigh, scheme.onSurfaceVariant),
      RolePair("surfaceContainerHighest / onSurface", scheme.surfaceContainerHighest, scheme.onSurface),
      RolePair("surfaceContainerHighest / onSurfaceVariant", scheme.surfaceContainerHighest, scheme.onSurfaceVariant),
      RolePair("surface / primary", scheme.surface, scheme.primary),
      RolePair("surface / tertiary", scheme.surface, scheme.tertiary),
      RolePair("surface / error", scheme.surface, scheme.error),
      RolePair("inverseSurface / inverseOnSurface", scheme.inverseSurface, scheme.inverseOnSurface),
      RolePair("inverseSurface / inversePrimary", scheme.inverseSurface, scheme.inversePrimary),
    )

    pairs.forEach { pair ->
      val ratio = contrastRatio(pair.background, pair.foreground)
      assertWithMessage("${pair.name} contrast ratio $ratio must be >= $WCAG_AA_NORMAL_TEXT")
        .that(ratio)
        .isAtLeast(WCAG_AA_NORMAL_TEXT)
    }
  }

  @Test
  fun expressiveContainerPairs_meetWcagAaaContrast() {
    val pairs = listOf(
      RolePair("primaryContainer / onPrimaryContainer", scheme.primaryContainer, scheme.onPrimaryContainer),
      RolePair("secondaryContainer / onSecondaryContainer", scheme.secondaryContainer, scheme.onSecondaryContainer),
      RolePair("tertiaryContainer / onTertiaryContainer", scheme.tertiaryContainer, scheme.onTertiaryContainer),
      RolePair("errorContainer / onErrorContainer", scheme.errorContainer, scheme.onErrorContainer),
    )

    pairs.forEach { pair ->
      val ratio = contrastRatio(pair.background, pair.foreground)
      assertWithMessage("${pair.name} contrast ratio $ratio must be >= $WCAG_AAA_NORMAL_TEXT")
        .that(ratio)
        .isAtLeast(WCAG_AAA_NORMAL_TEXT)
    }
  }

  @Test
  fun surfaceContainerLadder_isStrictlyMonotonicInLuminance() {
    val ladder = listOf(
      "surfaceContainerLowest" to scheme.surfaceContainerLowest,
      "surface" to scheme.surface,
      "surfaceContainerLow" to scheme.surfaceContainerLow,
      "surfaceContainer" to scheme.surfaceContainer,
      "surfaceContainerHigh" to scheme.surfaceContainerHigh,
      "surfaceContainerHighest" to scheme.surfaceContainerHighest,
    )

    ladder.zipWithNext().forEach { (brighter, darker) ->
      val brighterLum = relativeLuminance(brighter.second)
      val darkerLum = relativeLuminance(darker.second)
      assertWithMessage(
        "${brighter.first} ($brighterLum) must be brighter than ${darker.first} ($darkerLum)",
      )
        .that(brighterLum)
        .isGreaterThan(darkerLum)
    }
  }

  private fun contrastRatio(first: Color, second: Color): Double {
    val lum1 = relativeLuminance(first)
    val lum2 = relativeLuminance(second)
    val lighter = maxOf(lum1, lum2)
    val darker = minOf(lum1, lum2)
    return (lighter + 0.05) / (darker + 0.05)
  }

  private fun relativeLuminance(color: Color): Double {
    val r = linearize(color.red.toDouble())
    val g = linearize(color.green.toDouble())
    val b = linearize(color.blue.toDouble())
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
  }

  private fun linearize(channel: Double): Double =
    if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

  private data class RolePair(val name: String, val background: Color, val foreground: Color)

  private companion object {
    const val WCAG_AA_NORMAL_TEXT = 4.5
    const val WCAG_AAA_NORMAL_TEXT = 7.0
  }
}
