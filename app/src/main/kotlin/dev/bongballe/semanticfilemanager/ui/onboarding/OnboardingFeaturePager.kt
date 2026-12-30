package dev.bongballe.semanticfilemanager.ui.onboarding

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmPrimaryButton
import dev.bongballe.semanticfilemanager.R
import kotlinx.coroutines.launch
import dev.bongballe.libs.design.R as DesignR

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
      Column(
        modifier = Modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        when (page) {
          0 -> SearchAndOcrSlideContent()
          1 -> ShareCleanSlideContent()
          else -> LivingDossiersSlideContent()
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
private fun SearchAndOcrSlideContent() {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = shapes.extraLarge,
      color = colors.surfaceContainerLow,
    ) {
      Column(
        modifier = Modifier.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = CircleShape,
          color = colors.surfaceContainerLowest,
          border = BorderStroke(1.5.dp, colors.primary),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              painter = painterResource(id = DesignR.drawable.ic_design_search),
              contentDescription = null,
              tint = colors.primary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "warranty for espresso machine",
              style = typography.bodyMediumEmphasized,
              color = colors.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        SearchResultPreviewCard(
          iconRes = R.drawable.ic_onboarding_doc,
          iconTint = colors.primary,
          fileName = "espresso-manual.pdf",
          badgeText = "Page 4",
          badgeContainerColor = colors.primaryContainer,
          badgeContentColor = colors.onPrimaryContainer,
        ) {
          Text(
            text = buildAnnotatedString {
              append("\"...24-month limited ")
              withStyle(
                SpanStyle(
                  background = colors.primaryContainer,
                  color = colors.onPrimaryContainer,
                  fontWeight = FontWeight.SemiBold,
                ),
              ) {
                append("warranty")
              }
              append(" covers boiler & pump...\"")
            },
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
          )
        }

        SearchResultPreviewCard(
          iconRes = R.drawable.ic_onboarding_image,
          iconTint = colors.tertiary,
          fileName = "IMG_receipt_scan.jpg",
          badgeText = "OCR",
          badgeContainerColor = colors.tertiaryContainer,
          badgeContentColor = colors.onTertiaryContainer,
        ) {
          Text(
            text = "Matched text inside photo · Downloads",
            style = typography.bodySmall,
            color = colors.onSurfaceVariant,
          )
        }
      }
    }

    SlideCopyBlock(
      eyebrow = "HYBRID SEMANTIC + OCR",
      title = "Search what's inside\nevery file",
      body = "Find clauses in PDFs and text inside screenshots in milliseconds, even offline.",
    )
  }
}

@Composable
private fun SearchResultPreviewCard(
  iconRes: Int,
  iconTint: androidx.compose.ui.graphics.Color,
  fileName: String,
  badgeText: String,
  badgeContainerColor: androidx.compose.ui.graphics.Color,
  badgeContentColor: androidx.compose.ui.graphics.Color,
  excerpt: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

  Surface(
    modifier = Modifier.fillMaxWidth(),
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
private fun ShareCleanSlideContent() {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = shapes.extraLarge,
      color = colors.surfaceContainerLow,
    ) {
      Column(
        modifier = Modifier.padding(18.dp),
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
            Surface(
              modifier = Modifier.rotate(-12f),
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
                  modifier = Modifier.size(18.dp),
                )
              }
              RedactedPreviewRow(label = "ID / Tax number", barWidth = 96.dp)
              RedactedPreviewRow(label = "Bank Routing", barWidth = 80.dp)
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
          }
        }

        Surface(
          shape = CircleShape,
          color = colors.primaryContainer,
          contentColor = colors.onPrimaryContainer,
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
              text = "Metadata & hidden text stripped",
              style = typography.labelMediumEmphasized,
            )
          }
        }
      }
    }

    SlideCopyBlock(
      eyebrow = "ON-DEVICE REDACTION",
      title = "Share Clean protects\nsensitive info",
      body = "Auto-detect IDs, bank numbers, and phones, burn permanent black boxes, and add a watermark.",
    )
  }
}

@Composable
private fun RedactedPreviewRow(
  label: String,
  barWidth: androidx.compose.ui.unit.Dp,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography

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
        .size(width = barWidth, height = 16.dp)
        .background(color = colors.onSurface, shape = MaterialTheme.shapes.extraSmall),
    )
  }
}

@Composable
private fun LivingDossiersSlideContent() {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val shapes = MaterialTheme.shapes

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = shapes.extraLarge,
      color = colors.surfaceContainerLow,
    ) {
      Column(
        modifier = Modifier.padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
          SourceFolderPill(label = "WhatsApp")
          SourceFolderPill(label = "Downloads")
          SourceFolderPill(label = "Screenshots")
        }

        val arrowColor = colors.primary
        Canvas(
          modifier = Modifier
            .fillMaxWidth(0.75f)
            .height(28.dp),
        ) {
          val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
          val centerX = size.width / 2f
          val bottomY = size.height - 2.dp.toPx()
          val leftX = size.width * 0.14f
          val rightX = size.width * 0.86f
          val topY = 2.dp.toPx()

          val leftPath = Path().apply {
            moveTo(leftX, topY)
            cubicTo(leftX, size.height * 0.6f, centerX, size.height * 0.45f, centerX, bottomY)
          }
          val rightPath = Path().apply {
            moveTo(rightX, topY)
            cubicTo(rightX, size.height * 0.6f, centerX, size.height * 0.45f, centerX, bottomY)
          }
          val headSize = 5.dp.toPx()
          val arrowHead = Path().apply {
            moveTo(centerX - headSize, bottomY - headSize)
            lineTo(centerX, bottomY)
            lineTo(centerX + headSize, bottomY - headSize)
          }

          drawPath(leftPath, color = arrowColor, style = stroke)
          drawPath(rightPath, color = arrowColor, style = stroke)
          drawLine(
            color = arrowColor,
            start = Offset(centerX, topY),
            end = Offset(centerX, bottomY),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
          )
          drawPath(arrowHead, color = arrowColor, style = stroke)
        }

        Surface(
          modifier = Modifier.fillMaxWidth(),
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
                Text(
                  text = "5 files",
                  style = typography.labelSmallEmphasized,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
              }
            }
            Text(
              text = "lease-signed.pdf · deposit-receipt.jpg · renter-policy.pdf + 2 more",
              style = typography.bodySmall,
              color = colors.onPrimaryContainer,
            )
          }
        }

        Text(
          text = "Original folders stay untouched",
          style = typography.bodySmall,
          color = colors.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
    }

    SlideCopyBlock(
      eyebrow = "ZERO-MOVE ORGANIZATION",
      title = "Living Dossiers without\nmoving files",
      body = "Scattered downloads, WhatsApp PDFs, and screenshots appear together " +
        "while original folders stay untouched.",
    )
  }
}

@Composable
private fun SourceFolderPill(label: String) {
  val colors = MaterialTheme.colorScheme
  Surface(
    shape = CircleShape,
    color = colors.surfaceContainerLowest,
    border = BorderStroke(1.dp, colors.surfaceContainerHigh),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMediumEmphasized,
      color = colors.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
