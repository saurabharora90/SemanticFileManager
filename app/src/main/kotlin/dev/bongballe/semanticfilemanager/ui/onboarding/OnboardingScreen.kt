package dev.bongballe.semanticfilemanager.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.semanticfilemanager.R
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
  onGrantAccessClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val isInspection = LocalInspectionMode.current
  var showPermissionsSheet by remember { mutableStateOf(false) }
  var heroVisible by remember { mutableStateOf(isInspection) }
  var detailsVisible by remember { mutableStateOf(isInspection) }
  var actionsVisible by remember { mutableStateOf(isInspection) }

  LaunchedEffect(isInspection) {
    if (!isInspection) {
      heroVisible = true
      delay(60L)
      detailsVisible = true
      delay(60L)
      actionsVisible = true
    }
  }

  Surface(
    modifier = modifier.fillMaxSize(),
    color = colors.surface,
    contentColor = colors.onSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .safeDrawingPadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp, vertical = 32.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      AnimatedVisibility(
        visible = heroVisible,
        enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 6 },
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          OnboardingHeroIllustration()
          Spacer(modifier = Modifier.height(28.dp))
          Text(
            text = "Your files,\nunderstood privately.",
            style = typography.displaySmallEmphasized,
            textAlign = TextAlign.Center,
          )
          Spacer(modifier = Modifier.height(12.dp))
          Text(
            text = "Search PDFs and screenshots by meaning, redact sensitive info, " +
              "and catch deadlines, all on your phone.",
            style = typography.bodyLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      }
      Spacer(modifier = Modifier.height(32.dp))
      AnimatedVisibility(
        visible = detailsVisible,
        enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 6 },
      ) {
        Column {
          PermissionRationaleCard(
            iconRes = R.drawable.ic_folder_key,
            iconContainerColor = colors.primary,
            iconTint = colors.onPrimary,
            title = "All files access",
            description = "Required to browse, search, and organize files across your device storage.",
          )
          Spacer(modifier = Modifier.height(12.dp))
          PermissionRationaleCard(
            iconRes = R.drawable.ic_shield_check,
            iconContainerColor = colors.primaryContainer,
            iconTint = colors.onPrimaryContainer,
            title = "Private on-device AI",
            description = "Your files and extracted text stay on your device. Documents are never uploaded.",
          )
        }
      }
      Spacer(modifier = Modifier.height(28.dp))
      AnimatedVisibility(
        visible = actionsVisible,
        enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 5 },
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          SfmPrimaryButton(
            onClick = onGrantAccessClick,
            modifier = Modifier
              .fillMaxWidth()
              .height(56.dp),
          ) {
            Text(
              text = "Grant file access",
              style = typography.titleMediumEmphasized,
            )
          }
          Spacer(modifier = Modifier.height(8.dp))
          TextButton(onClick = { showPermissionsSheet = true }) {
            Text(
              text = "Learn how permissions work",
              style = typography.labelLargeEmphasized,
            )
          }
        }
      }
    }
  }

  if (showPermissionsSheet) {
    SfmModalBottomSheet(onDismissRequest = { showPermissionsSheet = false }) {
      PermissionsExplainerSheetContent(
        onDismiss = { showPermissionsSheet = false },
      )
    }
  }
}

@Composable
private fun OnboardingHeroIllustration(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val shapes = MaterialTheme.shapes

  Box(
    modifier = modifier.size(width = 160.dp, height = 132.dp),
    contentAlignment = Alignment.Center,
  ) {
    // Soft organic halo behind the layered folder.
    Box(
      modifier = Modifier
        .size(124.dp)
        .background(color = colors.secondaryContainer.copy(alpha = 0.65f), shape = CircleShape),
    )
    // Document card peeking out from behind the folder lip.
    Surface(
      modifier = Modifier
        .size(width = 64.dp, height = 76.dp)
        .offset(x = (-16).dp, y = (-20).dp)
        .rotate(-10f),
      shape = shapes.medium,
      color = colors.surfaceContainerLowest,
      shadowElevation = 1.dp,
    ) {
      Column(
        modifier = Modifier.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Box(
          modifier = Modifier
            .size(width = 26.dp, height = 10.dp)
            .background(color = colors.primary, shape = CircleShape),
        )
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(color = colors.outlineVariant, shape = CircleShape),
        )
        Box(
          modifier = Modifier
            .fillMaxWidth(0.78f)
            .height(4.dp)
            .background(color = colors.outlineVariant, shape = CircleShape),
        )
      }
    }
    // Second tilted card representing screenshots.
    Surface(
      modifier = Modifier
        .size(width = 58.dp, height = 70.dp)
        .offset(x = 18.dp, y = (-16).dp)
        .rotate(10f),
      shape = shapes.medium,
      color = colors.surfaceContainerHigh,
      shadowElevation = 1.dp,
    ) {}
    // Folder tab.
    Box(
      modifier = Modifier
        .size(width = 48.dp, height = 18.dp)
        .offset(x = (-30).dp, y = (-20).dp)
        .background(color = colors.primaryContainer, shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)),
    )
    // Foreground folder body.
    Surface(
      modifier = Modifier
        .size(width = 112.dp, height = 76.dp)
        .offset(y = 14.dp),
      shape = shapes.largeIncreased,
      color = colors.primaryContainer,
      shadowElevation = 2.dp,
    ) {
      Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_folder_outlined),
          contentDescription = null,
          tint = colors.onPrimaryContainer.copy(alpha = 0.25f),
          modifier = Modifier.size(40.dp),
        )
      }
    }
    // Privacy shield badge anchored at bottom-right corner.
    Surface(
      modifier = Modifier
        .size(48.dp)
        .offset(x = 46.dp, y = 36.dp),
      shape = shapes.large,
      color = colors.primary,
      contentColor = colors.onPrimary,
      shadowElevation = 3.dp,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_shield_check),
          contentDescription = null,
          modifier = Modifier.size(26.dp),
        )
      }
    }
  }
}

@Composable
private fun PermissionRationaleCard(
  @DrawableRes iconRes: Int,
  iconContainerColor: Color,
  iconTint: Color,
  title: String,
  description: String,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = shapes.extraLarge,
    color = colors.surfaceContainerLow,
    contentColor = colors.onSurface,
  ) {
    Row(
      modifier = Modifier.padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Surface(
        modifier = Modifier.size(48.dp),
        shape = shapes.large,
        color = iconContainerColor,
        contentColor = iconTint,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
          )
        }
      }
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = title,
          style = typography.titleMediumEmphasized,
        )
        Text(
          text = description,
          style = typography.bodyMedium,
          color = colors.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun PermissionsExplainerSheetContent(
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val typography = MaterialTheme.typography

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 24.dp)
      .padding(bottom = 32.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Text(
      text = "How permissions work",
      style = typography.headlineSmallEmphasized,
    )
    ExplainerItem(
      title = "Files on your device",
      body = "Scans shared storage on your device so you can browse and search all your files, " +
        "skipping Android/data, Android/obb, and hidden system folders.",
    )
    ExplainerItem(
      title = "Documents stay on device",
      body = "Indexing, OCR, search, and redaction run locally on your device. " +
        "Cloud backup is disabled and your documents are never uploaded.",
    )
    ExplainerItem(
      title = "Safe by default",
      body = "Virtual Dossiers never move files on disk. Moving items to Trash keeps them " +
        "recoverable for 30 days.",
    )
    Spacer(modifier = Modifier.height(4.dp))
    SfmPrimaryButton(
      onClick = onDismiss,
      modifier = Modifier
        .fillMaxWidth()
        .height(48.dp),
    ) {
      Text(
        text = "Got it",
        style = typography.labelLargeEmphasized,
      )
    }
  }
}

@Composable
private fun ExplainerItem(
  title: String,
  body: String,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(
      text = title,
      style = typography.titleSmallEmphasized,
    )
    Text(
      text = body,
      style = typography.bodyMedium,
      color = colors.onSurfaceVariant,
    )
  }
}
