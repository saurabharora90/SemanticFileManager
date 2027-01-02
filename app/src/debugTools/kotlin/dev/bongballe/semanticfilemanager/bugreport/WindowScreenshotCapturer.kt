package dev.bongballe.semanticfilemanager.bugreport

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal class CapturedScreenshot(val pngBytes: ByteArray, val widthPx: Int, val heightPx: Int)

/**
 * Captures the active [Activity] window pixels before the bug report sheet opens, preferring
 * [PixelCopy] for hardware-accelerated Compose surfaces and falling back to [View.draw].
 */
internal object WindowScreenshotCapturer {
  private const val LOG_TAG = "WindowScreenshotCapturer"
  private const val PIXEL_COPY_TIMEOUT_MS = 2_000L

  @Suppress("TooGenericExceptionCaught")
  suspend fun captureWindowPng(
    activity: Activity,
    ioContext: CoroutineContext,
  ): CapturedScreenshot? {
    val window = activity.window ?: run {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Cannot capture screenshot: activity window is null" }
      return null
    }
    val decorView = window.decorView
    val width = decorView.width
    val height = decorView.height
    if (width <= 0 || height <= 0) {
      logcat(LogPriority.WARN, tag = LOG_TAG) {
        "Cannot capture screenshot: invalid decorView size ${width}x$height"
      }
      return null
    }

    val bitmap = try {
      createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (e: Exception) {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Failed to allocate screenshot bitmap: ${e.asLog()}" }
      return null
    }

    return try {
      val pixelCopyResult = requestPixelCopy(window, bitmap)
      if (pixelCopyResult != PixelCopy.SUCCESS) {
        logcat(LogPriority.DEBUG, tag = LOG_TAG) {
          "PixelCopy returned $pixelCopyResult; falling back to decorView.draw()"
        }
        decorView.draw(Canvas(bitmap))
      }

      val pngBytes = withContext(ioContext) {
        val output = ByteArrayOutputStream()
        val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        if (!ok) null else output.toByteArray()
      }
      if (pngBytes == null) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Failed to compress captured screenshot to PNG" }
        null
      } else {
        CapturedScreenshot(pngBytes = pngBytes, widthPx = width, heightPx = height)
      }
    } catch (e: Exception) {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Window screenshot capture failed: ${e.asLog()}" }
      null
    } finally {
      bitmap.recycle()
    }
  }

  private suspend fun requestPixelCopy(
    window: android.view.Window,
    bitmap: Bitmap,
  ): Int? = withTimeoutOrNull(PIXEL_COPY_TIMEOUT_MS) {
    suspendCancellableCoroutine { continuation ->
      try {
        PixelCopy.request(
          window,
          bitmap,
          { resultCode ->
            if (continuation.isActive) {
              continuation.resume(resultCode)
            }
          },
          Handler(Looper.getMainLooper()),
        )
      } catch (e: IllegalArgumentException) {
        logcat(LogPriority.DEBUG, tag = LOG_TAG) { "PixelCopy threw IllegalArgumentException: ${e.asLog()}" }
        if (continuation.isActive) {
          continuation.resume(null)
        }
      }
    }
  }
}
