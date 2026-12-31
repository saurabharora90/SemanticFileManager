package dev.bongballe.semanticfilemanager.ui.onboarding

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.libs.design.rememberLazyAnimatedDp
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
  val clampedInitial = initialPage.coerceIn(0, FEATURE_PAGE_COUNT - 1)
  val pagerState = rememberPagerState(initialPage = clampedInitial, pageCount = { FEATURE_PAGE_COUNT })
  val coroutineScope = rememberCoroutineScope()
  val currentPage = pagerState.currentPage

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
            text = "On your phone",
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
          PagerIndicatorDot(
            index = index,
            isSelected = currentPage == index,
            onClick = {
              coroutineScope.launch {
                pagerState.animateScrollToPage(index)
              }
            },
          )
        }
      }

      val isLastPage = currentPage == FEATURE_PAGE_COUNT - 1
      SfmPrimaryButton(
        onClick = {
          if (isLastPage) {
            onContinueClick()
          } else {
            coroutineScope.launch {
              pagerState.animateScrollToPage(currentPage + 1)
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
private fun PagerIndicatorDot(
  index: Int,
  isSelected: Boolean,
  onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  val dotWidth = rememberLazyAnimatedDp(
    targetValue = if (isSelected) 24.dp else 8.dp,
    animationSpec = motion.fastSpatialSpec(),
  )
  val dotColor = rememberLazyAnimatedColor(
    targetValue = if (isSelected) colors.primary else colors.outlineVariant,
    animationSpec = motion.fastEffectsSpec(),
  )
  Box(
    modifier = Modifier
      .height(8.dp)
      .layout { measurable, constraints ->
        val widthPx = constraints.constrainWidth(dotWidth.value.roundToPx().coerceAtLeast(0))
        val placeable = measurable.measure(
          Constraints.fixed(width = widthPx, height = constraints.maxHeight),
        )
        layout(placeable.width, placeable.height) {
          placeable.placeRelative(0, 0)
        }
      }
      .clip(CircleShape)
      .drawBehind { drawRect(color = dotColor.value) }
      .semantics {
        contentDescription = "Slide ${index + 1} of $FEATURE_PAGE_COUNT"
        selected = isSelected
      }
      .clickable(role = Role.Tab, onClick = onClick),
  )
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
      eyebrow = "INSTANT SEARCH",
      title = "Search inside\nevery file",
      body = "Look up words inside PDFs, documents, and screenshots — fast, and completely offline.",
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
      eyebrow = "SHARE CLEAN",
      title = "Hide private details\nbefore you share",
      body = "Black out IDs, bank details, and phone numbers in a tap, with an optional watermark.",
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
      eyebrow = "COLLECTIONS",
      title = "Related files, grouped\nfor you",
      body = "Downloads, WhatsApp PDFs, and screenshots come together automatically, " +
        "while your folders stay just as you left them.",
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
