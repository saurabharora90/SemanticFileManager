package dev.bongballe.semanticfilemanager.bugreport

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.theme.SemanticFileManagerTheme
import java.io.ByteArrayOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class BugReportSheetScreenshotTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun bug_report_sheet_ready() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            BugReportSheetContent(
              state = BugReportUiState.Ready(
                draft = createTestBugReportDraft(),
                note = "Indexing stalled at 12 of 40 PDFs.",
              ),
              onNoteChange = {},
              onToggleScreenshot = {},
              onToggleLogs = {},
              onSaveToDownloads = {},
              onShareFiles = {},
              onDismiss = {},
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun bug_report_sheet_saved() {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        SemanticFileManagerTheme(dynamicColor = false) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            BugReportSheetContent(
              state = BugReportUiState.Ready(
                draft = createTestBugReportDraft(),
                savedResult = ExportResult(
                  directoryLabel = "Downloads/SemanticFileManager-Reports",
                  savedFileNames = listOf(
                    "sfm-bug-20261228-081500-screenshot.png",
                    "sfm-bug-20261228-081500-logcat.txt",
                  ),
                ),
              ),
              onNoteChange = {},
              onToggleScreenshot = {},
              onToggleLogs = {},
              onSaveToDownloads = {},
              onShareFiles = {},
              onDismiss = {},
            )
          }
        }
      }
    }
    composeTestRule.onRoot().captureRoboImage()
  }
}

internal fun createTestBugReportDraft(): BugReportDraft {
  val bitmap = createBitmap(412, 240, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  canvas.drawColor("#F9F8F3".toColorInt())
  val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#D8EAD9".toColorInt() }
  canvas.drawRoundRect(24f, 28f, 388f, 118f, 24f, 24f, cardPaint)
  val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = "#1B432A".toColorInt()
    textSize = 22f
  }
  canvas.drawText("Index up to date", 44f, 70f, textPaint)
  val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = "#2D5A3D".toColorInt()
    textSize = 15f
  }
  canvas.drawText("128 indexed · 42 unchanged", 44f, 96f, subPaint)
  val secondCard = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#F3EFE6".toColorInt() }
  canvas.drawRoundRect(24f, 134f, 388f, 212f, 24f, 24f, secondCard)
  val out = ByteArrayOutputStream()
  bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
  bitmap.recycle()

  val logLines = listOf(
    "2026-12-28 08:14:52.104 I/SemanticFileManagerApp [main]: SemanticFileManager started: version=1.0 (1)",
    "2026-12-28 08:14:53.018 I/MainActivity [main]: MainActivity.onCreate: hasAllFilesAccess=true",
    "2026-12-28 08:14:53.402 I/IndexWorker [WM.task-1]: IndexWorker started: attempt=0",
    "2026-12-28 08:14:55.881 W/DefaultDocumentIndexer [DefaultIO]: Skipping doc after extractPages IOException",
  )

  return BugReportDraft(
    reportId = "20261228-081500",
    screenshotFileName = "sfm-bug-20261228-081500-screenshot.png",
    logFileName = "sfm-bug-20261228-081500-logcat.txt",
    screenshot = CapturedScreenshot(pngBytes = out.toByteArray(), widthPx = 1080, heightPx = 2400),
    metadata = BugReportMetadata(
      timestampIso = "2026-12-28T08:15:00Z",
      applicationId = "dev.bongballe.semanticfilemanager.dev",
      versionName = "1.0",
      versionCode = 1,
      buildType = "debug",
      manufacturer = "Google",
      model = "Pixel 9",
      androidRelease = "16",
      sdkInt = 36,
      abis = "arm64-v8a",
      ramMb = 12288,
      hasAllFilesAccess = true,
      indexProgressSummary = "Indexing(12/40)",
    ),
    appLogLines = logLines,
    systemLogcat = SystemLogcatResult.Captured(List(142) { "12-28 08:14:55.000 D/Sys: line $it" }),
    logPreviewLines = logLines,
  )
}
