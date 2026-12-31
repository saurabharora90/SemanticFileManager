package dev.bongballe.libs.design

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.bongballe.libs.model.DocumentType
import java.io.File

@Composable
fun rememberFilePreviewRequest(
  context: Context,
  file: File,
  visualKind: FileVisualKind,
  lastModifiedEpochMillis: Long,
  sizeBytes: Long,
  cacheTier: String = FilePreviewRequest.DEFAULT_SIZE_TIER,
  sizePx: Int? = null,
  crossfade: Boolean = true,
): ImageRequest = remember(
  context,
  file,
  visualKind,
  lastModifiedEpochMillis,
  sizeBytes,
  cacheTier,
  sizePx,
  crossfade,
) {
  val previewRequest = FilePreviewRequest(
    file = file,
    kind = visualKind,
    lastModifiedEpochMillis = lastModifiedEpochMillis,
    sizeBytes = sizeBytes,
    sizeTier = cacheTier,
  )
  val cacheKey = previewRequest.cacheKey()
  ImageRequest.Builder(context)
    .data(previewRequest)
    .memoryCacheKey(cacheKey)
    .diskCacheKey(cacheKey)
    .apply {
      if (sizePx != null && sizePx > 0) {
        size(sizePx, sizePx)
      }
    }
    .crossfade(crossfade)
    .build()
}

/** Tonal rounded badge displaying a file's category icon. */
@Composable
fun SfmFileTypeIconBadge(
  type: DocumentType,
  modifier: Modifier = Modifier,
  fileName: String = "",
) {
  val visualKind = remember(fileName, type) { FileVisualKind.resolve(fileName, type) }
  SfmFileTypeIconBadgeContent(
    visualKind = visualKind,
    modifier = modifier,
  )
}

@Composable
internal fun SfmFileTypeIconBadgeContent(
  visualKind: FileVisualKind,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val (containerColor, iconTint) = when (visualKind) {
    FileVisualKind.PDF -> colors.tertiaryContainer to colors.onTertiaryContainer
    FileVisualKind.IMAGE -> colors.secondaryContainer to colors.onSecondaryContainer
    FileVisualKind.DOCX -> colors.primaryContainer to colors.onPrimaryContainer
    FileVisualKind.HTML -> colors.tertiaryContainer to colors.onTertiaryContainer
    FileVisualKind.TEXT -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    FileVisualKind.AUDIO -> colors.secondaryContainer to colors.onSecondaryContainer
    FileVisualKind.VIDEO -> colors.primaryContainer to colors.onPrimaryContainer
    FileVisualKind.ARCHIVE -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    FileVisualKind.OTHER -> colors.surfaceContainerHigh to colors.onSurfaceVariant
  }
  Box(
    modifier = modifier
      .clip(MaterialTheme.shapes.medium)
      .background(containerColor),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = painterResource(id = visualKind.iconRes),
      contentDescription = null,
      tint = iconTint,
      modifier = Modifier.size(22.dp),
    )
  }
}

/** Shared file thumbnail preview with immediate icon-badge fallback, optional tap-to-open, and video play overlay. */
@Composable
fun SfmFileThumbnail(
  file: File?,
  displayName: String,
  documentType: DocumentType,
  lastModifiedEpochMillis: Long,
  sizeBytes: Long,
  modifier: Modifier = Modifier,
  cacheTier: String = FilePreviewRequest.DEFAULT_SIZE_TIER,
  isPreview: Boolean = LocalInspectionMode.current,
  context: Context = LocalContext.current,
  targetSizePx: Int? = null,
  onClick: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.medium
  val visualKind = remember(displayName, documentType) {
    FileVisualKind.resolve(displayName, documentType)
  }
  val showAsyncPreview = !isPreview && file != null && visualKind.supportsThumbnailPreview
  val tracksLoadedState = visualKind.isDocumentPaperPreview || visualKind == FileVisualKind.VIDEO
  val loadedState = if (tracksLoadedState) {
    remember(file?.path, visualKind, lastModifiedEpochMillis, sizeBytes, cacheTier) {
      mutableStateOf(false)
    }
  } else {
    null
  }
  val previewLoaded = loadedState?.value == true
  val clickModifier = if (onClick != null) {
    Modifier
      .semantics(mergeDescendants = true) {
        contentDescription = "Open $displayName"
      }
      .clickable(
        role = Role.Button,
        onClickLabel = "Open $displayName",
        onClick = onClick,
      )
  } else {
    Modifier
  }
  val borderModifier = if (previewLoaded && visualKind.isDocumentPaperPreview) {
    Modifier.border(width = 1.dp, color = colors.outlineVariant.copy(alpha = 0.7f), shape = shape)
  } else {
    Modifier
  }

  Box(
    modifier = modifier
      .clip(shape)
      .then(clickModifier)
      .then(borderModifier),
  ) {
    SfmFileTypeIconBadgeContent(
      visualKind = visualKind,
      modifier = Modifier.fillMaxSize(),
    )
    if (showAsyncPreview) {
      val request = rememberFilePreviewRequest(
        context = context,
        file = file,
        visualKind = visualKind,
        lastModifiedEpochMillis = lastModifiedEpochMillis,
        sizeBytes = sizeBytes,
        cacheTier = cacheTier,
        sizePx = targetSizePx,
        crossfade = false,
      )
      AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = if (visualKind.isDocumentPaperPreview) Alignment.TopCenter else Alignment.Center,
        onSuccess = if (loadedState != null) {
          { loadedState.value = true }
        } else {
          null
        },
        onError = if (loadedState != null) {
          { loadedState.value = false }
        } else {
          null
        },
        modifier = Modifier.fillMaxSize(),
      )
    }
    if (previewLoaded && visualKind == FileVisualKind.VIDEO) {
      Box(
        modifier = Modifier
          .align(Alignment.Center)
          .size(20.dp)
          .clip(CircleShape)
          .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(id = R.drawable.ic_design_play),
          contentDescription = null,
          tint = Color.White,
          modifier = Modifier.size(12.dp),
        )
      }
    }
  }
}

/** Default slot composables for file rows built on [SfmListItemCard]. */
object SfmFileRowDefaults {
  @Composable
  fun Title(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleSmallEmphasized,
  ) {
    Text(
      text = text,
      style = style,
      maxLines = 1,
      overflow = TextOverflow.MiddleEllipsis,
      modifier = modifier,
    )
  }

  @Composable
  fun Subtitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current.copy(alpha = 0.78f),
    overflow: TextOverflow = TextOverflow.MiddleEllipsis,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = color,
      maxLines = 1,
      overflow = overflow,
      modifier = modifier,
    )
  }
}
