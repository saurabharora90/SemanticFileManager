package dev.bongballe.features.now

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.unit.dp
import dev.bongballe.libs.design.SfmOutlinedButton
import dev.bongballe.libs.design.rememberLazyAnimatedColor
import dev.bongballe.libs.model.IndexProgress

@Composable
internal fun NowIndexStatusCard(
  indexProgress: IndexProgress,
  onScanPhotosNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val motion = MaterialTheme.motionScheme
  val shape = MaterialTheme.shapes.extraLarge
  val isError = indexProgress is IndexProgress.Failed
  val targetContainerColor = when {
    isError -> colors.errorContainer
    indexProgress is IndexProgress.Completed -> colors.primaryContainer
    else -> colors.secondaryContainer
  }
  val targetContentColor = when {
    isError -> colors.onErrorContainer
    indexProgress is IndexProgress.Completed -> colors.onPrimaryContainer
    else -> colors.onSecondaryContainer
  }
  val containerColor = rememberLazyAnimatedColor(
    targetValue = targetContainerColor,
    animationSpec = motion.defaultEffectsSpec(),
  )
  val contentColorState = rememberLazyAnimatedColor(
    targetValue = targetContentColor,
    animationSpec = motion.defaultEffectsSpec(),
  )
  val contentColor = contentColorState.value

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = shape,
    color = Color.Transparent,
    contentColor = contentColor,
  ) {
    AnimatedContent(
      targetState = indexProgress,
      contentKey = ::indexProgressBranchKey,
      transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
      modifier = Modifier.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
          drawOutline(outline = outline, color = containerColor.value)
        }
      },
      label = "indexStatusContent",
    ) { progress ->
      Column(
        modifier = Modifier
          .animateContentSize(motion.defaultSpatialSpec())
          .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        when (progress) {
          is IndexProgress.Idle -> {
            Text(text = "Local index ready", style = typography.titleLargeEmphasized)
            Text(
              text = "New documents and screenshots are scanned automatically on-device.",
              style = typography.bodyMedium,
            )
          }
          is IndexProgress.Scanning -> {
            Text(text = "Scanning storage", style = typography.titleLargeEmphasized)
            Text(
              text = "${progress.discoveredCount} files discovered so far.",
              style = typography.bodyMedium,
            )
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth(),
              color = contentColor,
              trackColor = contentColor.copy(alpha = 0.2f),
            )
          }
          is IndexProgress.Indexing -> {
            val title = if (progress.isFullMediaPass) {
              "Indexing photos & documents"
            } else {
              "Indexing local documents"
            }
            Text(text = title, style = typography.titleLargeEmphasized)
            val fileLabel = progress.currentDocumentName?.let { " ($it)" }.orEmpty()
            Text(
              text = "${progress.processedCount} of ${progress.totalCount}$fileLabel",
              style = typography.bodyMedium,
            )
            val animatedFraction by animateFloatAsState(
              targetValue = progress.fraction,
              animationSpec = motion.defaultEffectsSpec(),
              label = "indexProgressFraction",
            )
            LinearProgressIndicator(
              progress = { animatedFraction },
              modifier = Modifier.fillMaxWidth(),
              color = contentColor,
              trackColor = contentColor.copy(alpha = 0.2f),
            )
          }
          is IndexProgress.Completed -> {
            val hasDeferredWork = progress.deferredCameraCount > 0 || progress.pendingOcrModelCount > 0
            val title = if (hasDeferredWork) "Documents up to date" else "Index up to date"
            Text(text = title, style = typography.titleLargeEmphasized)
            Text(
              text = "${progress.indexedCount} indexed · ${progress.skippedCount} unchanged",
              style = typography.bodyMedium,
            )
            if (hasDeferredWork) {
              val detailParts = buildList {
                if (progress.deferredCameraCount > 0) {
                  val noun = if (progress.deferredCameraCount == 1) "photo" else "photos"
                  add(
                    "${progress.deferredCameraCount} camera $noun queued to scan while charging and idle.",
                  )
                }
                if (progress.pendingOcrModelCount > 0) {
                  val noun = if (progress.pendingOcrModelCount == 1) "file" else "files"
                  add(
                    "${progress.pendingOcrModelCount} $noun waiting for an on-device OCR model download.",
                  )
                }
              }
              Text(
                text = detailParts.joinToString(" "),
                style = typography.bodyMedium,
              )
              if (progress.deferredCameraCount > 0) {
                Spacer(modifier = Modifier.height(2.dp))
                SfmOutlinedButton(
                  onClick = onScanPhotosNow,
                  contentColor = contentColor,
                ) {
                  Text(
                    text = "Scan photos now",
                    style = typography.labelLargeEmphasized,
                  )
                }
              }
            }
          }
          is IndexProgress.Failed -> {
            Text(text = "Indexing paused", style = typography.titleLargeEmphasized)
            Text(text = progress.message, style = typography.bodyMedium)
          }
        }
      }
    }
  }
}

private fun indexProgressBranchKey(progress: IndexProgress): String = when (progress) {
  IndexProgress.Idle -> "idle"
  is IndexProgress.Scanning -> "scanning"
  is IndexProgress.Indexing -> "indexing"
  is IndexProgress.Completed -> "completed"
  is IndexProgress.Failed -> "failed"
}
