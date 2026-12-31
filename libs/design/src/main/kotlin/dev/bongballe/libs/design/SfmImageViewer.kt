package dev.bongballe.libs.design

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import java.io.File
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

private val VIEWER_BACKDROP_COLOR = Color(0xFF0B0D10)
private val VIEWER_SCRIM_COLOR = Color(0xCC0B0D10)
private val VIEWER_CONTROL_CONTAINER_COLOR = Color.Black.copy(alpha = 0.42f)
private const val MAX_ZOOM_SCALE = 4f
private const val MAX_DOT_INDICATORS = 8

/** Immutable entry displayed inside [SfmImageViewerDialog] and [SfmImageViewerContent]. */
data class SfmImageViewerItem(
  val key: String,
  val file: File?,
  val displayName: String,
  val subtitle: String = "",
  val lastModifiedEpochMillis: Long = 0L,
  val sizeBytes: Long = 0L,
  val isSelectedForTrash: Boolean? = null,
)

/**
 * Full-screen edge-to-edge dialog hosting [SfmImageViewerContent] above the current screen or
 * modal bottom sheet.
 */
@Composable
fun SfmImageViewerDialog(
  items: List<SfmImageViewerItem>,
  initialKey: String,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  subtitleFormatter: (SfmImageViewerItem) -> String = { it.subtitle },
  onToggleSelection: ((SfmImageViewerItem) -> Unit)? = null,
  onOpenExternal: ((SfmImageViewerItem) -> Unit)? = null,
  selectionNotice: (@Composable () -> Unit)? = null,
  pageContent: @Composable (item: SfmImageViewerItem, isCurrentPage: Boolean, onToggleChrome: () -> Unit) -> Unit =
    { item, isCurrentPage, onToggleChrome ->
      SfmImageViewerDefaults.ZoomableImagePage(
        item = item,
        isCurrentPage = isCurrentPage,
        onToggleChrome = onToggleChrome,
      )
    },
) {
  val latestOnDismissRequest by rememberUpdatedState(onDismissRequest)
  if (items.isEmpty()) {
    LaunchedEffect(Unit) {
      latestOnDismissRequest()
    }
    return
  }

  val hasBottomOverlay = selectionNotice != null ||
    (onToggleSelection != null && items.any { it.isSelectedForTrash != null }) ||
    items.size in 2..MAX_DOT_INDICATORS

  Dialog(
    onDismissRequest = onDismissRequest,
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false,
    ),
  ) {
    ConfigureDarkDialogSystemBars()
    SfmImageViewerContent(
      items = items,
      initialKey = initialKey,
      onDismissRequest = onDismissRequest,
      modifier = modifier,
      subtitleFormatter = subtitleFormatter,
      topBarActions = onOpenExternal?.let { openExternal ->
        { currentItem ->
          SfmImageViewerDefaults.OpenExternalAction(
            displayName = currentItem.displayName,
            onClick = { openExternal(currentItem) },
          )
        }
      },
      bottomBar = if (hasBottomOverlay) {
        { _, currentIndex, _ ->
          SfmImageViewerDefaults.BottomOverlay(
            items = items,
            currentIndex = currentIndex,
            onToggleSelection = onToggleSelection,
            selectionNotice = selectionNotice,
          )
        }
      } else {
        null
      },
      pageContent = pageContent,
    )
  }
}

/**
 * Full-screen swipeable image pager with toggleable top/bottom chrome, slot-based actions, and
 * optional Trash selection toggle synced directly from [items].
 */
@Composable
fun SfmImageViewerContent(
  items: List<SfmImageViewerItem>,
  initialKey: String,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  subtitleFormatter: (SfmImageViewerItem) -> String = { it.subtitle },
  topBarActions: (@Composable RowScope.(SfmImageViewerItem) -> Unit)? = null,
  bottomBar: (@Composable (item: SfmImageViewerItem, currentIndex: Int, totalCount: Int) -> Unit)? = null,
  pageContent: @Composable (item: SfmImageViewerItem, isCurrentPage: Boolean, onToggleChrome: () -> Unit) -> Unit =
    { item, isCurrentPage, onToggleChrome ->
      SfmImageViewerDefaults.ZoomableImagePage(
        item = item,
        isCurrentPage = isCurrentPage,
        onToggleChrome = onToggleChrome,
      )
    },
) {
  if (items.isEmpty()) return
  val motion = MaterialTheme.motionScheme
  val initialIndex = remember(initialKey) {
    items.indexOfFirst { it.key == initialKey }.coerceAtLeast(0)
  }
  val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { items.size })
  var chromeVisible by rememberSaveable { mutableStateOf(true) }
  val currentIndex = pagerState.currentPage.coerceIn(0, items.lastIndex)
  val currentItem = items[currentIndex]

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(VIEWER_BACKDROP_COLOR),
  ) {
    HorizontalPager(
      state = pagerState,
      key = { index -> items[index].key },
      beyondViewportPageCount = 1,
      modifier = Modifier
        .fillMaxSize()
        .testTag(SfmImageViewerDefaults.PAGER_TEST_TAG),
    ) { page ->
      val item = items[page]
      pageContent(
        item,
        pagerState.settledPage == page,
        { chromeVisible = !chromeVisible },
      )
    }

    AnimatedVisibility(
      visible = chromeVisible,
      enter = fadeIn(motion.fastEffectsSpec()),
      exit = fadeOut(motion.fastEffectsSpec()),
      modifier = Modifier.align(Alignment.TopCenter),
      label = "imageViewerTopBar",
    ) {
      ViewerTopOverlayBar(
        currentItem = currentItem,
        currentIndex = currentIndex,
        totalCount = items.size,
        subtitleFormatter = subtitleFormatter,
        onDismissRequest = onDismissRequest,
        actions = topBarActions,
      )
    }

    AnimatedVisibility(
      visible = chromeVisible && bottomBar != null,
      enter = fadeIn(motion.fastEffectsSpec()),
      exit = fadeOut(motion.fastEffectsSpec()),
      modifier = Modifier.align(Alignment.BottomCenter),
      label = "imageViewerBottomBar",
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .background(
            Brush.verticalGradient(colors = listOf(Color.Transparent, VIEWER_SCRIM_COLOR)),
          )
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
          .padding(horizontal = 16.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
      ) {
        bottomBar?.invoke(currentItem, currentIndex, items.size)
      }
    }
  }
}

@Composable
private fun ViewerTopOverlayBar(
  currentItem: SfmImageViewerItem,
  currentIndex: Int,
  totalCount: Int,
  subtitleFormatter: (SfmImageViewerItem) -> String,
  onDismissRequest: () -> Unit,
  actions: (@Composable RowScope.(SfmImageViewerItem) -> Unit)?,
) {
  val typography = MaterialTheme.typography
  val metadataLine = remember(
    currentItem.subtitle,
    currentItem.sizeBytes,
    currentItem.lastModifiedEpochMillis,
    currentIndex,
    totalCount,
    subtitleFormatter,
  ) {
    val subtitle = subtitleFormatter(currentItem)
    buildList {
      if (totalCount > 1) add("${currentIndex + 1} of $totalCount")
      if (subtitle.isNotBlank()) add(subtitle)
    }.joinToString(" · ")
  }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .background(
        Brush.verticalGradient(colors = listOf(VIEWER_SCRIM_COLOR, Color.Transparent)),
      ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Surface(
        onClick = onDismissRequest,
        modifier = Modifier.size(44.dp),
        shape = CircleShape,
        color = VIEWER_CONTROL_CONTAINER_COLOR,
        contentColor = Color.White,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            painter = painterResource(id = R.drawable.ic_design_arrow_back),
            contentDescription = "Close",
            modifier = Modifier.size(20.dp),
          )
        }
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = currentItem.displayName,
          style = typography.titleMediumEmphasized,
          color = Color.White,
          maxLines = 1,
          overflow = TextOverflow.MiddleEllipsis,
        )
        if (metadataLine.isNotEmpty()) {
          Text(
            text = metadataLine,
            style = typography.bodySmall,
            color = Color.White.copy(alpha = 0.80f),
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
          )
        }
      }

      if (actions != null) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          actions(currentItem)
        }
      }
    }
  }
}

@Composable
private fun ConfigureDarkDialogSystemBars() {
  if (LocalInspectionMode.current) return
  val view = LocalView.current
  SideEffect {
    val dialogWindow = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
    dialogWindow.setDimAmount(0f)
    dialogWindow.isNavigationBarContrastEnforced = false
    val controller = WindowCompat.getInsetsController(dialogWindow, view)
    controller.isAppearanceLightStatusBars = false
    controller.isAppearanceLightNavigationBars = false
  }
}

/** Default slot composables for [SfmImageViewerDialog] and [SfmImageViewerContent]. */
object SfmImageViewerDefaults {
  const val PAGER_TEST_TAG = "sfm_image_viewer_pager"
  const val LOADING_TEST_TAG = "sfm_image_viewer_loading"

  @Composable
  fun OpenExternalAction(
    displayName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    Surface(
      onClick = onClick,
      modifier = modifier.size(44.dp),
      shape = CircleShape,
      color = VIEWER_CONTROL_CONTAINER_COLOR,
      contentColor = Color.White,
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(id = R.drawable.ic_design_open_in_new),
          contentDescription = "Open $displayName with another app",
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }

  @Composable
  fun BottomOverlay(
    items: List<SfmImageViewerItem>,
    currentIndex: Int,
    modifier: Modifier = Modifier,
    onToggleSelection: ((SfmImageViewerItem) -> Unit)? = null,
    selectionNotice: (@Composable () -> Unit)? = null,
  ) {
    val currentItem = items.getOrNull(currentIndex) ?: return
    val selectedForTrash = currentItem.isSelectedForTrash
    val showToggle = selectedForTrash != null && onToggleSelection != null
    val showDots = items.size in 2..MAX_DOT_INDICATORS
    if (selectionNotice == null && !showToggle && !showDots) return

    Column(
      modifier = modifier,
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      selectionNotice?.invoke()
      if (selectedForTrash != null && onToggleSelection != null) {
        TrashSelectionToggle(
          selectedForTrash = selectedForTrash,
          onToggle = { onToggleSelection(currentItem) },
        )
      }
      if (showDots) {
        ViewerPageDots(items = items, currentIndex = currentIndex)
      }
    }
  }

  @Composable
  fun TrashSelectionToggle(
    selectedForTrash: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val motion = MaterialTheme.motionScheme
    val containerColor by animateColorAsState(
      targetValue = if (selectedForTrash) colors.tertiary else colors.secondaryContainer,
      animationSpec = motion.fastEffectsSpec(),
      label = "viewerTrashToggleContainer",
    )
    val contentColor by animateColorAsState(
      targetValue = if (selectedForTrash) colors.onTertiary else colors.onSecondaryContainer,
      animationSpec = motion.fastEffectsSpec(),
      label = "viewerTrashToggleContent",
    )

    Surface(
      modifier = modifier
        .heightIn(min = 48.dp)
        .clip(CircleShape)
        .toggleable(
          value = selectedForTrash,
          role = Role.Checkbox,
          onValueChange = { onToggle() },
        ),
      shape = CircleShape,
      color = containerColor,
      contentColor = contentColor,
      shadowElevation = 4.dp,
    ) {
      Row(
        modifier = Modifier.padding(start = 14.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        AnimatedContent(
          targetState = selectedForTrash,
          transitionSpec = {
            (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.75f)) togetherWith
              (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.75f))
          },
          label = "viewerTrashCheckBadge",
        ) { trashed ->
          if (trashed) {
            Box(
              modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(colors.onTertiary),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                painter = painterResource(id = R.drawable.ic_design_check),
                contentDescription = null,
                tint = colors.tertiary,
                modifier = Modifier.size(14.dp),
              )
            }
          } else {
            Box(
              modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .border(
                  width = 1.5.dp,
                  color = colors.onSecondaryContainer.copy(alpha = 0.65f),
                  shape = CircleShape,
                ),
            )
          }
        }
        Text(
          text = if (selectedForTrash) "Selected for Trash" else "Keep",
          style = typography.labelLargeEmphasized,
          maxLines = 1,
        )
      }
    }
  }

  @Composable
  fun AllCopiesTrashNotice(
    modifier: Modifier = Modifier,
    text: String = "All copies will move to Trash",
  ) {
    val colors = MaterialTheme.colorScheme
    Surface(
      modifier = modifier,
      shape = CircleShape,
      color = colors.tertiaryContainer,
      contentColor = colors.onTertiaryContainer,
    ) {
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmallEmphasized,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
      )
    }
  }

  @Composable
  fun ZoomableImagePage(
    item: SfmImageViewerItem,
    isCurrentPage: Boolean,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    val context = LocalContext.current
    val latestOnToggleChrome by rememberUpdatedState(onToggleChrome)
    val zoomableState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = MAX_ZOOM_SCALE))
    val imageState = rememberZoomableImageState(zoomableState)
    var loadState by remember(item.file?.path, item.lastModifiedEpochMillis, item.sizeBytes) {
      mutableStateOf(if (item.file != null) ViewerImageLoadState.LOADING else ViewerImageLoadState.ERROR)
    }

    LaunchedEffect(isCurrentPage) {
      if (!isCurrentPage && (zoomableState.zoomFraction ?: 0f) > 0f) {
        zoomableState.resetZoom(animationSpec = SnapSpec())
      }
    }

    val request = remember(context, item.file, item.lastModifiedEpochMillis, item.sizeBytes) {
      item.file?.let {
        buildImageViewerRequest(
          context = context,
          item = item,
          onStart = { loadState = ViewerImageLoadState.LOADING },
          onSuccess = { loadState = ViewerImageLoadState.SUCCESS },
          onError = { loadState = ViewerImageLoadState.ERROR },
        )
      }
    }

    Box(
      modifier = modifier.fillMaxSize(),
      contentAlignment = Alignment.Center,
    ) {
      if (request != null) {
        ZoomableAsyncImage(
          model = request,
          contentDescription = item.displayName,
          state = imageState,
          contentScale = ContentScale.Fit,
          onClick = { latestOnToggleChrome() },
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        val interactionSource = remember { MutableInteractionSource() }
        Box(
          modifier = Modifier
            .fillMaxSize()
            .clickable(
              interactionSource = interactionSource,
              indication = null,
              onClick = { latestOnToggleChrome() },
            ),
        )
      }

      when {
        loadState == ViewerImageLoadState.ERROR -> ViewerLoadErrorState()
        !imageState.isImageDisplayed -> CircularProgressIndicator(
          color = Color.White.copy(alpha = 0.85f),
          trackColor = Color.White.copy(alpha = 0.2f),
          strokeWidth = 3.dp,
          modifier = Modifier
            .size(32.dp)
            .testTag(SfmImageViewerDefaults.LOADING_TEST_TAG),
        )
      }
    }
  }
}

@Composable
private fun ViewerPageDots(
  items: List<SfmImageViewerItem>,
  currentIndex: Int,
) {
  val colors = MaterialTheme.colorScheme
  val motion = MaterialTheme.motionScheme
  Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    items.forEachIndexed { index, item ->
      val isActive = index == currentIndex
      val width by animateDpAsState(
        targetValue = if (isActive) 20.dp else 7.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "viewerDotWidth",
      )
      val baseColor = when (item.isSelectedForTrash) {
        true -> colors.tertiary
        false -> colors.secondaryContainer
        null -> Color.White
      }
      val dotColor by animateColorAsState(
        targetValue = baseColor.copy(alpha = if (isActive) 1f else 0.45f),
        animationSpec = motion.fastEffectsSpec(),
        label = "viewerDotColor",
      )
      Box(
        modifier = Modifier
          .size(width = width, height = 7.dp)
          .clip(CircleShape)
          .background(dotColor),
      )
    }
  }
}

@Composable
private fun ViewerLoadErrorState() {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      painter = painterResource(id = R.drawable.ic_design_image),
      contentDescription = null,
      tint = Color.White.copy(alpha = 0.72f),
      modifier = Modifier.size(40.dp),
    )
    Text(
      text = "Couldn't load image",
      style = MaterialTheme.typography.bodyMedium,
      color = Color.White.copy(alpha = 0.80f),
    )
  }
}

private enum class ViewerImageLoadState {
  LOADING,
  SUCCESS,
  ERROR,
}

internal fun buildImageViewerRequest(
  context: Context,
  item: SfmImageViewerItem,
  onStart: (() -> Unit)? = null,
  onSuccess: (() -> Unit)? = null,
  onError: (() -> Unit)? = null,
): ImageRequest {
  val key = "viewer:${item.file?.absolutePath.orEmpty()}:${item.lastModifiedEpochMillis}:${item.sizeBytes}"
  return ImageRequest.Builder(context)
    .data(item.file)
    .precision(Precision.INEXACT)
    .scale(Scale.FIT)
    .memoryCacheKey(key)
    .diskCachePolicy(CachePolicy.DISABLED)
    .crossfade(true)
    .apply {
      if (onStart != null || onSuccess != null || onError != null) {
        listener(
          onStart = { onStart?.invoke() },
          onSuccess = { _, _ -> onSuccess?.invoke() },
          onError = { _, _ -> onError?.invoke() },
        )
      }
    }
    .build()
}
