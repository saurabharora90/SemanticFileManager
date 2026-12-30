package dev.bongballe.semanticfilemanager.ui.onboarding

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.semanticfilemanager.R
import kotlinx.coroutines.launch

private const val FEATURE_PAGE_COUNT = 3

@Composable
internal fun OnboardingFeaturePager(
  onSkipClick: () -> Unit,
  onContinueClick: () -> Unit,
  modifier: Modifier = Modifier,
  initialPage: Int = 0,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val clampedInitial = initialPage.coerceIn(0, FEATURE_PAGE_COUNT - 1)
  val pagerState = rememberPagerState(initialPage = clampedInitial, pageCount = { FEATURE_PAGE_COUNT })
  val coroutineScope = rememberCoroutineScope()

  Column(
    modifier = modifier
      .fillMaxSize()
      .padding(horizontal = 24.dp, vertical = 16.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Surface(
        shape = CircleShape,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            painter = painterResource(id = R.drawable.ic_shield_check),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "On-device",
            style = typography.labelMediumEmphasized,
          )
        }
      }
      TextButton(onClick = onSkipClick) {
        Text(
          text = "Skip",
          style = typography.labelLargeEmphasized,
          color = colors.primary,
        )
      }
    }

    HorizontalPager(
      state = pagerState,
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) { page ->
      val isPageActive = pagerState.settledPage == page
      Column(
        modifier = Modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        when (page) {
          0 -> SearchAndOcrSlideContent(isActive = isPageActive)
          1 -> ShareCleanSlideContent(isActive = isPageActive)
          else -> LivingDossiersSlideContent(isActive = isPageActive)
        }
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 8.dp, bottom = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        repeat(FEATURE_PAGE_COUNT) { index ->
          val isSelected = pagerState.currentPage == index
          val dotWidth by animateDpAsState(
            targetValue = if (isSelected) 24.dp else 8.dp,
            animationSpec = motion.fastSpatialSpec(),
            label = "onboardingDotWidth",
          )
          val dotColor by animateColorAsState(
            targetValue = if (isSelected) colors.primary else colors.outlineVariant,
            animationSpec = motion.fastEffectsSpec(),
            label = "onboardingDotColor",
          )
          Box(
            modifier = Modifier
              .size(width = dotWidth, height = 8.dp)
              .clip(CircleShape)
              .background(dotColor)
              .semantics {
                contentDescription = "Slide ${index + 1} of $FEATURE_PAGE_COUNT"
                selected = isSelected
              }
              .clickable(role = Role.Tab) {
                coroutineScope.launch {
                  pagerState.animateScrollToPage(index)
                }
              },
          )
        }
      }

      val isLastPage = pagerState.currentPage == FEATURE_PAGE_COUNT - 1
      SfmPrimaryButton(
        onClick = {
          if (isLastPage) {
            onContinueClick()
          } else {
            coroutineScope.launch {
              pagerState.animateScrollToPage(pagerState.currentPage + 1)
            }
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .height(56.dp),
      ) {
        Text(
          text = if (isLastPage) "Continue" else "Next",
          style = typography.titleMediumEmphasized,
        )
      }
    }
  }
}

@Composable
private fun SearchAndOcrSlideContent(isActive: Boolean) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp),
  ) {
    SearchAndOcrPreviewCard(isActive = isActive)

    SlideCopyBlock(
      eyebrow = "HYBRID SEMANTIC + OCR",
      title = "Search what's inside\nevery file",
      body = "Find clauses in PDFs and text inside screenshots in milliseconds, even offline.",
    )
  }
}

@Composable
private fun ShareCleanSlideContent(isActive: Boolean) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp),
  ) {
    ShareCleanPreviewCard(isActive = isActive)

    SlideCopyBlock(
      eyebrow = "ON-DEVICE REDACTION",
      title = "Share Clean protects\nsensitive info",
      body = "Auto-detect IDs, bank numbers, and phones, burn permanent black boxes, and add a watermark.",
    )
  }
}

@Composable
private fun LivingDossiersSlideContent(isActive: Boolean) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp),
  ) {
    LivingDossiersPreviewCard(isActive = isActive)

    SlideCopyBlock(
      eyebrow = "ZERO-MOVE ORGANIZATION",
      title = "Living Dossiers without\nmoving files",
      body = "Scattered downloads, WhatsApp PDFs, and screenshots appear together " +
        "while original folders stay untouched.",
    )
  }
}

@Composable
private fun SlideCopyBlock(
  eyebrow: String,
  title: String,
  body: String,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text(
      text = eyebrow,
      style = typography.labelMediumEmphasized,
      color = colors.primary,
      textAlign = TextAlign.Center,
    )
    Text(
      text = title,
      style = typography.headlineMediumEmphasized,
      color = colors.onSurface,
      textAlign = TextAlign.Center,
    )
    Text(
      text = body,
      style = typography.bodyMedium,
      color = colors.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}
