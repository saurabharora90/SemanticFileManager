package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.theme.SemanticFileManagerTheme

@Composable
internal fun DesignShowcase(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = colors.surface,
    contentColor = colors.onSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmTopBar(
          title = { SfmTopBar.Title("Files") },
          actions = {
            SfmTopBar.ActionPill {
              SfmTopBar.ActionButton(
                iconRes = R.drawable.ic_design_search,
                contentDescription = "Search",
                onClick = {},
              )
              SfmTopBar.PillDivider()
              SfmTopBar.SettingsButton(onClick = {})
            }
          },
        )
        SfmTopBar(
          navigationIcon = { SfmTopBar.BackButton(onClick = {}) },
          title = { SfmTopBar.CompactTitle("Apartment") },
          actions = { SfmTopBar.CloseButton(onClick = {}) },
        )
      }

      val chips = listOf("Folders", "Dossiers", "Types", "Trash")
      SfmChipRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
        items(chips) { label ->
          val selected = label == "Folders"
          SfmFilterChip(selected = selected, onClick = {}) {
            SfmFilterChip.Label(text = label, selected = selected)
          }
        }
      }

      Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmCommandBar(
          onClick = {},
          leadingContent = { SfmCommandBar.SearchIcon() },
          trailingContent = { SfmCommandBar.SparkleIcon() },
        ) {
          SfmCommandBar.Placeholder("Search or ask your files...")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          SfmPrimaryButton(onClick = {}) {
            Text(text = "Primary", style = typography.labelLargeEmphasized)
          }
          SfmTonalButton(onClick = {}) {
            Text(text = "Tonal", style = typography.labelLargeEmphasized)
          }
          SfmOutlinedButton(onClick = {}) {
            Text(text = "Outlined", style = typography.labelLargeEmphasized)
          }
        }

        SfmSectionHeader(
          title = { SfmSectionHeader.Title("Badges & Rows") },
          trailingContent = {
            SfmStatusBadge(tone = SfmBadgeTone.Secondary) {
              Text(text = "42.8 GB free", style = typography.labelMediumEmphasized)
            }
          },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SfmStatusBadge(tone = SfmBadgeTone.Neutral) {
            Text(text = "30d left", style = typography.labelSmallEmphasized)
          }
          SfmStatusBadge(tone = SfmBadgeTone.Warning) {
            Text(text = "Due in 12d", style = typography.labelSmallEmphasized)
          }
          SfmStatusBadge(tone = SfmBadgeTone.Error) {
            Text(text = "Duplicate", style = typography.labelSmallEmphasized)
          }
          SfmStatusBadge(tone = SfmBadgeTone.Outline) {
            Text(text = "Download", style = typography.labelSmallEmphasized)
          }
        }

        SfmListItemCard(
          headlineContent = {
            Text(text = "Lease_2027_Final.pdf", style = typography.titleSmallEmphasized)
          },
          supportingContent = {
            Text(
              text = "2.4 MB · Today",
              style = typography.bodySmall,
              color = colors.onSurfaceVariant,
            )
          },
          trailingContent = {
            SfmStatusBadge(tone = SfmBadgeTone.Warning) {
              Text(text = "Due in 12d", style = typography.labelSmallEmphasized)
            }
          },
          onClick = {},
        )

        SfmListItemCard(
          selected = true,
          headlineContent = {
            Text(text = "PayStub_Dec2026.pdf", style = typography.titleSmallEmphasized)
          },
          supportingContent = {
            Text(text = "Selected state", style = typography.bodySmall)
          },
          onClick = {},
        )

        SfmEmptyStateCard(
          icon = {
            Icon(
              painter = painterResource(id = R.drawable.ic_design_sparkle),
              contentDescription = null,
              tint = colors.onSurfaceVariant,
              modifier = Modifier.size(32.dp),
            )
          },
          title = {
            Text(text = "No items yet", style = typography.titleMediumEmphasized)
          },
          subtitle = {
            Text(
              text = "Shared slot-based empty state card.",
              style = typography.bodyMedium,
              color = colors.onSurfaceVariant,
            )
          },
        )
      }
    }
  }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
internal fun DesignShowcasePreview() {
  SemanticFileManagerTheme(dynamicColor = false) {
    DesignShowcase()
  }
}
