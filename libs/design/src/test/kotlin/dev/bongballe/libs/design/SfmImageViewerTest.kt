package dev.bongballe.libs.design

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.graphics.Color as AndroidColor

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class SfmImageViewerTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  private lateinit var tempDir: File

  @Before
  fun setUp() {
    tempDir = Files.createTempDirectory("sfm_image_viewer_test").toFile()
  }

  @After
  fun tearDown() {
    tempDir.deleteRecursively()
  }

  @Test
  fun browseMode_startsAtInitialKeySwipesPagesAndInvokesActions() {
    var dismissed = 0
    val externalOpens = mutableListOf<String>()
    val items = listOf(
      SfmImageViewerItem(key = "a.jpg", file = null, displayName = "First.jpg", subtitle = "1.0 MB · Dec 20"),
      SfmImageViewerItem(key = "b.jpg", file = null, displayName = "Second.jpg", subtitle = "2.1 MB · Dec 21"),
      SfmImageViewerItem(key = "c.jpg", file = null, displayName = "Third.jpg", subtitle = "3.4 MB · Dec 22"),
    )

    composeTestRule.setContentWithTheme {
      SfmImageViewerDialog(
        items = items,
        initialKey = "b.jpg",
        onDismissRequest = { dismissed++ },
        onOpenExternal = { externalOpens.add(it.key) },
        pageContent = { item, _, onToggleChrome ->
          StubPage(label = item.displayName, onTap = onToggleChrome)
        },
      )
    }

    composeTestRule.onNodeWithText("Second.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithText("2 of 3 · 2.1 MB · Dec 21").assertIsDisplayed()
    composeTestRule.onNodeWithText("Keep").assertDoesNotExist()
    composeTestRule.onNodeWithText("Selected for Trash").assertDoesNotExist()

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Third.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithText("3 of 3 · 3.4 MB · Dec 22").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Open Third.jpg with another app").performClick()
    assertThat(externalOpens).containsExactly("c.jpg")

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeRight() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Second.jpg").assertIsDisplayed()

    // Single tap toggles chrome off and back on.
    composeTestRule.onNodeWithText("PAGE:Second.jpg").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Second.jpg").assertDoesNotExist()

    composeTestRule.onNodeWithText("PAGE:Second.jpg").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Second.jpg").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("Close").performClick()
    assertThat(dismissed).isEqualTo(1)
  }

  @Test
  fun selectionMode_syncsLiveToggleStateWithoutResettingPage() {
    var items by mutableStateOf(
      listOf(
        SfmImageViewerItem(
          key = "keep.jpg",
          file = null,
          displayName = "Original.jpg",
          subtitle = "1.2 MB · Documents",
          isSelected = false,
        ),
        SfmImageViewerItem(
          key = "copy.jpg",
          file = null,
          displayName = "IMG_Copy.jpg",
          subtitle = "1.2 MB · WhatsApp",
          isSelected = true,
        ),
      ),
    )

    composeTestRule.setContentWithTheme {
      val allSelected = items.all { it.isSelected == true }
      SfmImageViewerDialog(
        items = items,
        initialKey = "copy.jpg",
        onDismissRequest = {},
        selectedLabel = "Selected for Trash",
        unselectedLabel = "Keep",
        onToggleSelection = { toggled ->
          items = items.map { item ->
            if (item.key == toggled.key) {
              item.copy(isSelected = !(item.isSelected ?: false))
            } else {
              item
            }
          }
        },
        selectionNotice = if (allSelected) {
          { SfmImageViewerDefaults.NoticePill("All copies will move to Trash") }
        } else {
          null
        },
        pageContent = { item, _, onToggleChrome ->
          StubPage(label = item.displayName, onTap = onToggleChrome)
        },
      )
    }

    composeTestRule.onNodeWithText("IMG_Copy.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithText("Selected for Trash").assertIsOn().performClick()
    composeTestRule.waitForIdle()

    // Page stays on IMG_Copy.jpg while checkmark updates live to Keep.
    composeTestRule.onNodeWithText("IMG_Copy.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithText("Keep").assertIsOff()

    // Swipe to Original.jpg and verify Keep -> Trash -> back to copy updates all-copies notice.
    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeRight() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Original.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithText("Keep").assertIsOff().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Selected for Trash").assertIsOn()
    composeTestRule.onNodeWithText("All copies will move to Trash").assertDoesNotExist()

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("IMG_Copy.jpg").assertIsDisplayed()
    composeTestRule.onNodeWithText("Keep").assertIsOff().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Selected for Trash").assertIsOn()
    composeTestRule.onNodeWithText("All copies will move to Trash").assertIsDisplayed()
  }

  @Test
  fun buildImageViewerRequest_disablesDiskCacheSetsCacheKeyAndLoadsRealPng(): Unit = runBlocking {
    val context = RuntimeEnvironment.getApplication()
    val pngFile = File(tempDir, "sample.png")
    val bitmap = createBitmap(64, 48).apply {
      eraseColor(AndroidColor.rgb(46, 125, 91))
    }
    pngFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    val item = SfmImageViewerItem(
      key = "sample.png",
      file = pngFile,
      displayName = "sample.png",
      subtitle = "4 KB · Pictures",
      lastModifiedEpochMillis = 12_345L,
      sizeBytes = pngFile.length(),
    )

    val request = buildImageViewerRequest(context, item)
    assertThat(request.data).isEqualTo(pngFile)
    assertThat(request.defined.sizeResolver).isNull()
    assertThat(request.precision).isEqualTo(Precision.INEXACT)
    assertThat(request.scale).isEqualTo(Scale.FIT)
    assertThat(request.diskCachePolicy).isEqualTo(CachePolicy.DISABLED)
    assertThat(request.memoryCacheKey).isEqualTo(
      "viewer:${pngFile.absolutePath}:12345:${pngFile.length()}",
    )

    val loader = ImageLoader.Builder(context).build()
    try {
      val result = loader.execute(request)
      assertThat(result).isInstanceOf(SuccessResult::class.java)
    } finally {
      loader.shutdown()
    }
  }

  @OptIn(DelicateCoilApi::class)
  @Test
  fun defaultZoomableImagePage_rendersRealPngWithoutError() {
    val pngFile = File(tempDir, "ui_sample.png")
    val bitmap = createBitmap(80, 60).apply {
      eraseColor(AndroidColor.rgb(33, 95, 160))
    }
    pngFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }

    val loadSuccess = AtomicBoolean(false)
    val imageLoader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
      .diskCache { null }
      .eventListener(
        object : EventListener() {
          override fun onSuccess(request: ImageRequest, result: SuccessResult) {
            if (request.data == pngFile) loadSuccess.set(true)
          }
        },
      )
      .build()
    SingletonImageLoader.setUnsafe(imageLoader)
    try {
      val item = SfmImageViewerItem(
        key = "ui_sample.png",
        file = pngFile,
        displayName = "ui_sample.png",
        subtitle = "2 KB · Pictures",
        lastModifiedEpochMillis = 1_000L,
        sizeBytes = pngFile.length(),
      )

      composeTestRule.setContentWithTheme {
        SfmImageViewerContent(
          items = listOf(item),
          initialKey = "ui_sample.png",
          onDismissRequest = {},
        )
      }

      composeTestRule.waitUntil(timeoutMillis = 5_000L) {
        loadSuccess.get() &&
          composeTestRule.onAllNodesWithTag(SfmImageViewerDefaults.LOADING_TEST_TAG)
            .fetchSemanticsNodes()
            .isEmpty()
      }
      composeTestRule.onNodeWithText("ui_sample.png").assertIsDisplayed()
      composeTestRule.onNodeWithContentDescription("ui_sample.png").assertIsDisplayed()
      composeTestRule.onNodeWithText("Couldn't load image").assertDoesNotExist()

      // Verify Telephoto's onClick toggles chrome off after double-tap timeout.
      composeTestRule.onNodeWithContentDescription("ui_sample.png").performClick()
      composeTestRule.mainClock.advanceTimeBy(600L)
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithText("ui_sample.png").assertDoesNotExist()
    } finally {
      SingletonImageLoader.reset()
      imageLoader.shutdown()
    }
  }

  @OptIn(DelicateCoilApi::class)
  @Test
  fun defaultZoomableImagePage_missingFileShowsErrorState() {
    val missingFile = File(tempDir, "missing.png")
    val loadErrored = AtomicBoolean(false)
    val imageLoader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
      .diskCache { null }
      .eventListener(
        object : EventListener() {
          override fun onError(request: ImageRequest, result: ErrorResult) {
            if (request.data == missingFile) loadErrored.set(true)
          }
        },
      )
      .build()
    SingletonImageLoader.setUnsafe(imageLoader)
    try {
      val item = SfmImageViewerItem(
        key = "missing.png",
        file = missingFile,
        displayName = "missing.png",
        subtitle = "0 B · Pictures",
      )

      composeTestRule.setContentWithTheme {
        SfmImageViewerContent(
          items = listOf(item),
          initialKey = "missing.png",
          onDismissRequest = {},
        )
      }

      composeTestRule.waitUntil(timeoutMillis = 5_000L) {
        loadErrored.get() &&
          composeTestRule.onAllNodesWithText("Couldn't load image").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithText("Couldn't load image").assertIsDisplayed()
      composeTestRule.onNodeWithTag(SfmImageViewerDefaults.LOADING_TEST_TAG).assertDoesNotExist()
    } finally {
      SingletonImageLoader.reset()
      imageLoader.shutdown()
    }
  }

  @Test
  fun browseMode_formatsSubtitleLazilyForActivePageOnly() {
    val formattedKeys = mutableListOf<String>()
    val items = listOf(
      SfmImageViewerItem(key = "a.jpg", file = null, displayName = "First.jpg", subtitle = "Alpha"),
      SfmImageViewerItem(key = "b.jpg", file = null, displayName = "Second.jpg", subtitle = "Beta"),
      SfmImageViewerItem(key = "c.jpg", file = null, displayName = "Third.jpg", subtitle = "Gamma"),
    )

    composeTestRule.setContentWithTheme {
      SfmImageViewerDialog(
        items = items,
        initialKey = "a.jpg",
        onDismissRequest = {},
        subtitleFormatter = { item ->
          formattedKeys.add(item.key)
          "Formatted ${item.subtitle}"
        },
        pageContent = { item, _, onToggleChrome ->
          StubPage(label = item.displayName, onTap = onToggleChrome)
        },
      )
    }

    composeTestRule.onNodeWithText("1 of 3 · Formatted Alpha").assertIsDisplayed()
    assertThat(formattedKeys).containsExactly("a.jpg")

    composeTestRule.onNodeWithTag(SfmImageViewerDefaults.PAGER_TEST_TAG).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("2 of 3 · Formatted Beta").assertIsDisplayed()
    assertThat(formattedKeys).containsExactly("a.jpg", "b.jpg")
  }

  @Test
  fun sfm_image_viewer_browse() {
    val items = listOf(
      SfmImageViewerItem(key = "1", file = null, displayName = "IMG_20261220_1420.jpg", subtitle = "2.4 MB · Dec 20"),
      SfmImageViewerItem(key = "2", file = null, displayName = "Passport_Scan.jpg", subtitle = "1.8 MB · Dec 21"),
      SfmImageViewerItem(key = "3", file = null, displayName = "Receipt_Cafe.png", subtitle = "640 KB · Dec 22"),
    )
    composeTestRule.setContentWithTheme {
      SfmImageViewerContent(
        items = items,
        initialKey = "2",
        onDismissRequest = {},
        topBarActions = { currentItem ->
          SfmImageViewerDefaults.OpenExternalAction(
            displayName = currentItem.displayName,
            onClick = {},
          )
        },
        bottomBar = { _, currentIndex, _ ->
          SfmImageViewerDefaults.BottomOverlay(items = items, currentIndex = currentIndex)
        },
        pageContent = { item, _, _ -> MockPhotoCanvas(label = item.displayName) },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun sfm_image_viewer_duplicate_keep() {
    val items = listOf(
      SfmImageViewerItem(
        key = "orig",
        file = null,
        displayName = "IMG-20250830-0001.jpg",
        subtitle = "1.0 MB · Documents",
        isSelected = false,
      ),
      SfmImageViewerItem(
        key = "copy",
        file = null,
        displayName = "IMG-20250830-WA0001.jpg",
        subtitle = "1.0 MB · WhatsApp",
        isSelected = true,
      ),
    )
    composeTestRule.setContentWithTheme {
      SfmImageViewerContent(
        items = items,
        initialKey = "orig",
        onDismissRequest = {},
        topBarActions = { currentItem ->
          SfmImageViewerDefaults.OpenExternalAction(
            displayName = currentItem.displayName,
            onClick = {},
          )
        },
        bottomBar = { _, currentIndex, _ ->
          SfmImageViewerDefaults.BottomOverlay(
            items = items,
            currentIndex = currentIndex,
            onToggleSelection = {},
          )
        },
        pageContent = { item, _, _ -> MockPhotoCanvas(label = item.displayName) },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun sfm_image_viewer_duplicate_trash_all() {
    val items = listOf(
      SfmImageViewerItem(
        key = "orig",
        file = null,
        displayName = "IMG-20250830-0001.jpg",
        subtitle = "1.0 MB · Documents",
        isSelected = true,
      ),
      SfmImageViewerItem(
        key = "copy",
        file = null,
        displayName = "IMG-20250830-WA0001.jpg",
        subtitle = "1.0 MB · WhatsApp",
        isSelected = true,
      ),
    )
    composeTestRule.setContentWithTheme {
      SfmImageViewerContent(
        items = items,
        initialKey = "copy",
        onDismissRequest = {},
        topBarActions = { currentItem ->
          SfmImageViewerDefaults.OpenExternalAction(
            displayName = currentItem.displayName,
            onClick = {},
          )
        },
        bottomBar = { _, currentIndex, _ ->
          SfmImageViewerDefaults.BottomOverlay(
            items = items,
            currentIndex = currentIndex,
            selectedLabel = "Selected for Trash",
            unselectedLabel = "Keep",
            onToggleSelection = {},
            selectionNotice = { SfmImageViewerDefaults.NoticePill("All copies will move to Trash") },
          )
        },
        pageContent = { item, _, _ -> MockPhotoCanvas(label = item.displayName) },
      )
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}

@Composable
private fun StubPage(
  label: String,
  onTap: () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  Box(
    modifier = Modifier
      .fillMaxSize()
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onTap,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Text(text = "PAGE:$label", color = Color.White)
  }
}

@Composable
private fun MockPhotoCanvas(label: String) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 16.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(3f / 4f)
        .clip(RoundedCornerShape(16.dp))
        .background(
          Brush.linearGradient(
            colors = listOf(Color(0xFF1F4E5F), Color(0xFF4C8577), Color(0xFF9FB89C)),
          ),
        )
        .padding(24.dp),
      verticalArrangement = Arrangement.Bottom,
    ) {
      Text(text = label, color = Color.White.copy(alpha = 0.85f))
    }
  }
}
