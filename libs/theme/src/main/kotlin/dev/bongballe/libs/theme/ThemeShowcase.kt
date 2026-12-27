package dev.bongballe.libs.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

@Composable
internal fun ThemeShowcase(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes

  Surface(
    modifier = modifier.fillMaxSize(),
    color = colors.surface,
    contentColor = colors.onSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Semantic Files",
          style = typography.displaySmallEmphasized,
        )
        Text(
          text = "Material 3 Expressive light fallback palette",
          style = typography.bodyMedium,
          color = colors.onSurfaceVariant,
        )
      }

      SectionTitle("Color Roles")
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ColorPairRow(
          firstLabel = "primary",
          firstBg = colors.primary,
          firstFg = colors.onPrimary,
          secondLabel = "primaryContainer",
          secondBg = colors.primaryContainer,
          secondFg = colors.onPrimaryContainer,
        )
        ColorPairRow(
          firstLabel = "secondary",
          firstBg = colors.secondary,
          firstFg = colors.onSecondary,
          secondLabel = "secondaryContainer",
          secondBg = colors.secondaryContainer,
          secondFg = colors.onSecondaryContainer,
        )
        ColorPairRow(
          firstLabel = "tertiary",
          firstBg = colors.tertiary,
          firstFg = colors.onTertiary,
          secondLabel = "tertiaryContainer",
          secondBg = colors.tertiaryContainer,
          secondFg = colors.onTertiaryContainer,
        )
        ColorPairRow(
          firstLabel = "error",
          firstBg = colors.error,
          firstFg = colors.onError,
          secondLabel = "errorContainer",
          secondBg = colors.errorContainer,
          secondFg = colors.onErrorContainer,
        )
        SwatchCard(
          label = "inverseSurface / inverseOnSurface",
          background = colors.inverseSurface,
          content = colors.inverseOnSurface,
          modifier = Modifier.fillMaxWidth(),
        )
      }

      SectionTitle("Surface Container Ladder")
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        LadderSwatch("Lowest", colors.surfaceContainerLowest, Modifier.weight(1f))
        LadderSwatch("Low", colors.surfaceContainerLow, Modifier.weight(1f))
        LadderSwatch("Base", colors.surfaceContainer, Modifier.weight(1f))
        LadderSwatch("High", colors.surfaceContainerHigh, Modifier.weight(1f))
        LadderSwatch("Highest", colors.surfaceContainerHighest, Modifier.weight(1f))
      }

      SectionTitle("Typography (Base vs Emphasized)")
      Surface(
        shape = shapes.largeIncreased,
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text("Headline Medium", style = typography.headlineMedium)
          Text("Headline Medium Emph", style = typography.headlineMediumEmphasized)
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Title Medium", style = typography.titleMedium)
            Text("Title Medium Emph", style = typography.titleMediumEmphasized)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Body Medium", style = typography.bodyMedium)
            Text("Body Medium Emph", style = typography.bodyMediumEmphasized)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Label Large", style = typography.labelLarge)
            Text("Label Large Emph", style = typography.labelLargeEmphasized)
          }
        }
      }

      SectionTitle("Shapes")
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        ShapeSample("S 8", shapes.small, Modifier.weight(1f))
        ShapeSample("M 12", shapes.medium, Modifier.weight(1f))
        ShapeSample("L 16", shapes.large, Modifier.weight(1f))
        ShapeSample("L+ 20", shapes.largeIncreased, Modifier.weight(1f))
        ShapeSample("XL 28", shapes.extraLarge, Modifier.weight(1f))
      }

      SectionTitle("Components")
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(onClick = {}) {
          Text("Primary")
        }
        FilledTonalButton(onClick = {}) {
          Text("Tonal")
        }
        OutlinedButton(onClick = {}) {
          Text("Outline")
        }
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = true,
          onClick = {},
          label = { Text("Folders") },
        )
        FilterChip(
          selected = false,
          onClick = {},
          label = { Text("Dossiers") },
        )
        Spacer(modifier = Modifier.weight(1f))
        Switch(checked = true, onCheckedChange = {})
      }
      Card(
        shape = shapes.extraLarge,
        colors = CardDefaults.cardColors(
          containerColor = colors.surfaceContainerLow,
          contentColor = colors.onSurface,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "Lease renewal due in 3 weeks",
            style = typography.titleMediumEmphasized,
          )
          Text(
            text = "Surface container card using MaterialTheme tokens only.",
            style = typography.bodyMedium,
            color = colors.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun SectionTitle(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelLargeEmphasized,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun ColorPairRow(
  firstLabel: String,
  firstBg: Color,
  firstFg: Color,
  secondLabel: String,
  secondBg: Color,
  secondFg: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    SwatchCard(
      label = firstLabel,
      background = firstBg,
      content = firstFg,
      modifier = Modifier.weight(1f),
    )
    SwatchCard(
      label = secondLabel,
      background = secondBg,
      content = secondFg,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun SwatchCard(
  label: String,
  background: Color,
  content: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(40.dp),
    shape = MaterialTheme.shapes.medium,
    color = background,
    contentColor = content,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMediumEmphasized,
      )
    }
  }
}

@Composable
private fun LadderSwatch(
  label: String,
  background: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(48.dp),
    shape = MaterialTheme.shapes.medium,
    color = background,
    contentColor = MaterialTheme.colorScheme.onSurface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(
      modifier = Modifier.padding(4.dp),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
      )
    }
  }
}

@Composable
private fun ShapeSample(
  label: String,
  shape: Shape,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(44.dp),
    shape = shape,
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
  ) {
    Column(
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmallEmphasized,
      )
    }
  }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 960)
@Composable
internal fun ThemeShowcasePreview() {
  SemanticFileManagerTheme(dynamicColor = false) {
    ThemeShowcase()
  }
}
