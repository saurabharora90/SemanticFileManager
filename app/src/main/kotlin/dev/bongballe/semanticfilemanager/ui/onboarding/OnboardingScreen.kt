package dev.bongballe.semanticfilemanager.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmModalBottomSheet
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.semanticfilemanager.R

private class OnboardingSyncKeyHolder(var hasAllFilesAccess: Boolean, var showNotificationStep: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
  hasAllFilesAccess: Boolean,
  onboardingCompleted: Boolean,
  showNotificationStep: Boolean,
  indexProgress: IndexProgress,
  onGrantAccessClick: () -> Unit,
  onAllowNotificationsClick: () -> Unit,
  onSkipNotificationsClick: () -> Unit,
  modifier: Modifier = Modifier,
  initialStep: OnboardingStep = resolveInitialOnboardingStep(
    onboardingCompleted = onboardingCompleted,
    hasAllFilesAccess = hasAllFilesAccess,
  ),
  initialFeaturePage: Int = 0,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  var step by rememberSaveable { mutableStateOf(initialStep) }
  var showPermissionsSheet by remember { mutableStateOf(false) }

  val lastSyncKey = remember {
    OnboardingSyncKeyHolder(
      hasAllFilesAccess = !hasAllFilesAccess,
      showNotificationStep = !showNotificationStep,
    )
  }
  SideEffect {
    if (
      lastSyncKey.hasAllFilesAccess != hasAllFilesAccess ||
      lastSyncKey.showNotificationStep != showNotificationStep
    ) {
      lastSyncKey.hasAllFilesAccess = hasAllFilesAccess
      lastSyncKey.showNotificationStep = showNotificationStep
      if (hasAllFilesAccess && showNotificationStep) {
        step = OnboardingStep.Notifications
      } else if (!hasAllFilesAccess && step == OnboardingStep.Notifications) {
        step = OnboardingStep.StorageAccess
      }
    }
  }

  BackHandler(enabled = step == OnboardingStep.StorageAccess && !onboardingCompleted) {
    step = OnboardingStep.Features
  }

  Surface(
    modifier = modifier.fillMaxSize(),
    color = colors.surface,
    contentColor = colors.onSurface,
  ) {
    AnimatedContent(
      targetState = step,
      transitionSpec = {
        val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
        (
          fadeIn(motion.defaultEffectsSpec()) +
            slideInHorizontally(motion.defaultSpatialSpec()) { width -> direction * (width / 5) }
          ) togetherWith (
          fadeOut(motion.fastEffectsSpec()) +
            slideOutHorizontally(motion.defaultSpatialSpec()) { width -> -direction * (width / 6) }
          )
      },
      modifier = Modifier
        .fillMaxSize()
        .safeDrawingPadding(),
      label = "onboardingStep",
    ) { currentStep ->
      when (currentStep) {
        OnboardingStep.Features -> OnboardingFeaturePager(
          initialPage = initialFeaturePage,
          onSkipClick = { step = OnboardingStep.StorageAccess },
          onContinueClick = { step = OnboardingStep.StorageAccess },
        )
        OnboardingStep.StorageAccess -> StorageAccessStepContent(
          showStepProgress = showNotificationStep && !onboardingCompleted,
          onGrantAccessClick = onGrantAccessClick,
          onLearnMoreClick = { showPermissionsSheet = true },
        )
        OnboardingStep.Notifications -> NotificationsRationaleStepContent(
          indexProgress = indexProgress,
          onAllowNotificationsClick = onAllowNotificationsClick,
          onSkipNotificationsClick = onSkipNotificationsClick,
        )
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
private fun StepProgressBar(
  filledSegments: Int,
  totalSegments: Int,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier = modifier
      .fillMaxWidth()
      .semantics { contentDescription = "Step $filledSegments of $totalSegments" },
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    repeat(totalSegments) { index ->
      Box(
        modifier = Modifier
          .weight(1f)
          .height(6.dp)
          .background(
            color = if (index < filledSegments) colors.primary else colors.surfaceContainerHigh,
            shape = CircleShape,
          ),
      )
    }
  }
}

@Composable
private fun StorageAccessStepContent(
  showStepProgress: Boolean,
  onGrantAccessClick: () -> Unit,
  onLearnMoreClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 24.dp, vertical = 16.dp),
  ) {
    if (showStepProgress) {
      StepProgressBar(
        filledSegments = 1,
        totalSegments = 2,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
      )
    }

    Column(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState()),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      OnboardingHeroIllustration()
      Spacer(modifier = Modifier.height(24.dp))
      if (showStepProgress) {
        Text(
          text = "STEP 1 OF 2",
          style = typography.labelMediumEmphasized,
          color = colors.primary,
          textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
      }
      Text(
        text = "Allow access to your files",
        style = typography.headlineLargeEmphasized,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Text(
        text = "Let the app browse your folders and search inside your PDFs, downloads, and screenshots.",
        style = typography.bodyLarge,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(28.dp))
      PermissionRationaleCard(
        iconRes = R.drawable.ic_folder_key,
        iconContainerColor = colors.primary,
        iconTint = colors.onPrimary,
        title = "All your folders",
        description = "Browse, search, and organize everything saved on your phone.",
      )
      Spacer(modifier = Modifier.height(12.dp))
      PermissionRationaleCard(
        iconRes = R.drawable.ic_shield_check,
        iconContainerColor = colors.primaryContainer,
        iconTint = colors.onPrimaryContainer,
        title = "100% on your phone",
        description = "Your files and search index never leave your phone.",
      )
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 12.dp, bottom = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      SfmPrimaryButton(
        onClick = onGrantAccessClick,
        modifier = Modifier
          .fillMaxWidth()
          .height(56.dp),
      ) {
        Text(
          text = "Allow file access",
          style = typography.titleMediumEmphasized,
        )
      }
      TextButton(onClick = onLearnMoreClick) {
        Text(
          text = "About permissions",
          style = typography.labelLargeEmphasized,
        )
      }
    }
  }
}

@Composable
private fun NotificationsRationaleStepContent(
  indexProgress: IndexProgress,
  onAllowNotificationsClick: () -> Unit,
  onSkipNotificationsClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 24.dp, vertical = 16.dp),
  ) {
    StepProgressBar(
      filledSegments = 2,
      totalSegments = 2,
      modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
    )

    Column(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState()),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      LiveIndexingStatusPill(indexProgress = indexProgress)
      Spacer(modifier = Modifier.height(24.dp))
      NotificationPreviewStack()
      Spacer(modifier = Modifier.height(28.dp))
      Text(
        text = "STEP 2 OF 2 · OPTIONAL",
        style = typography.labelMediumEmphasized,
        color = colors.primary,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = "Helpful reminders,\nno spam",
        style = typography.headlineLargeEmphasized,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Text(
        text = "Get a heads-up for upcoming renewals, duplicate files, and other intelligent reminders.",
        style = typography.bodyMedium,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(18.dp))
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        color = colors.surfaceContainerLow,
      ) {
        Text(
          text = buildAnnotatedString {
            append("Everything also shows up in your ")
            withStyle(SpanStyle(color = colors.onSurface, fontWeight = FontWeight.Bold)) {
              append("Now")
            }
            append(" tab whenever you open the app.")
          },
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 12.dp, bottom = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      SfmPrimaryButton(
        onClick = onAllowNotificationsClick,
        modifier = Modifier
          .fillMaxWidth()
          .height(56.dp),
      ) {
        Text(
          text = "Allow notifications",
          style = typography.titleMediumEmphasized,
        )
      }
      TextButton(onClick = onSkipNotificationsClick) {
        Text(
          text = "Not now",
          style = typography.labelLargeEmphasized,
        )
      }
    }
  }
}

@Composable
private fun LiveIndexingStatusPill(indexProgress: IndexProgress) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val isInspection = LocalInspectionMode.current
  val shouldPulse = !isInspection && indexProgress !is IndexProgress.Completed
  val dotAlphaState: State<Float>? = if (shouldPulse) {
    val transition = rememberInfiniteTransition(label = "indexingDotPulse")
    transition.animateFloat(
      initialValue = 1f,
      targetValue = 0.35f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 900),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "indexingDotAlpha",
    )
  } else {
    null
  }

  Surface(
    shape = CircleShape,
    color = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(
        modifier = Modifier
          .size(8.dp)
          .graphicsLayer { alpha = dotAlphaState?.value ?: 1f }
          .background(color = colors.primary, shape = CircleShape),
      )
      Text(
        text = formatIndexingStatusPillText(indexProgress),
        style = typography.labelMediumEmphasized,
      )
    }
  }
}

@Composable
private fun NotificationPreviewStack() {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp),
      shape = shapes.largeIncreased,
      color = colors.surfaceContainerLowest,
      border = BorderStroke(1.dp, colors.surfaceContainerHigh),
      shadowElevation = 1.dp,
    ) {
      Column(
        modifier = Modifier.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
            Box(
              modifier = Modifier
                .size(20.dp)
                .background(color = colors.primaryContainer, shape = CircleShape),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                painter = painterResource(id = R.drawable.ic_folder),
                contentDescription = null,
                tint = colors.onPrimaryContainer,
                modifier = Modifier.size(12.dp),
              )
            }
            Text(
              text = "Semantic File Manager · now",
              style = typography.labelSmallEmphasized,
              color = colors.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            text = "Stop",
            style = typography.labelSmallEmphasized,
            color = colors.primary,
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Indexing local documents",
            style = typography.titleSmallEmphasized,
            color = colors.onSurface,
          )
          Text(
            text = "Indexed 18 of 42 documents",
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
          )
        }
        LinearProgressIndicator(
          progress = { 0.44f },
          modifier = Modifier
            .fillMaxWidth()
            .height(5.dp),
          color = colors.primary,
          trackColor = colors.surfaceContainerHigh,
          strokeCap = StrokeCap.Round,
          gapSize = 0.dp,
          drawStopIndicator = {},
        )
      }
    }

    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = shapes.largeIncreased,
      color = colors.surfaceContainerLowest,
      border = BorderStroke(1.5.dp, colors.tertiaryContainer),
      shadowElevation = 4.dp,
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
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier = Modifier
                .size(20.dp)
                .background(color = colors.tertiaryContainer, shape = CircleShape),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                painter = painterResource(id = R.drawable.ic_onboarding_calendar),
                contentDescription = null,
                tint = colors.tertiary,
                modifier = Modifier.size(12.dp),
              )
            }
            Text(
              text = "Deadline found · now",
              style = typography.labelSmallEmphasized,
              color = colors.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Box(
            modifier = Modifier
              .size(8.dp)
              .background(color = colors.tertiary, shape = CircleShape),
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Insurance renews Nov 15",
            style = typography.titleMediumEmphasized,
            color = colors.onSurface,
          )
          Text(
            text = "in 3 weeks · policy-2026.pdf",
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
          Text(
            text = "Add to calendar",
            style = typography.labelMediumEmphasized,
            color = colors.primary,
          )
          Text(
            text = "Open",
            style = typography.labelMediumEmphasized,
            color = colors.onSurfaceVariant,
          )
        }
      }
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
      title = "Only your personal files",
      body = "You can browse and search folders like Downloads, Documents, and Photos. " +
        "Hidden system and app folders are skipped.",
    )
    ExplainerItem(
      title = "Everything stays on your phone",
      body = "Search, reading text in photos, and redaction all run locally. " +
        "Cloud backup is off, and your files are never uploaded.",
    )
    ExplainerItem(
      title = "Your folders stay untouched",
      body = "Collections group related files without moving or changing anything on your phone.",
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
