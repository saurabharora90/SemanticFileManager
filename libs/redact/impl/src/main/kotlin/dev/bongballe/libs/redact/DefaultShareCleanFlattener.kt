package dev.bongballe.libs.redact

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.core.graphics.withRotation
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.NormalizedRect
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.hypot
import kotlin.time.TimeSource
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal interface PdfDocumentWriter : AutoCloseable {
  fun addPage(pageNumber: Int, widthPt: Int, heightPt: Int, bitmap: Bitmap)
  fun writeTo(outputFile: File)
}

internal class AndroidPdfDocumentWriter : PdfDocumentWriter {
  private val document = PdfDocument()
  private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

  override fun addPage(pageNumber: Int, widthPt: Int, heightPt: Int, bitmap: Bitmap) {
    val pageInfo = PdfDocument.PageInfo.Builder(widthPt, heightPt, pageNumber).create()
    val page = document.startPage(pageInfo)
    val srcRect = Rect(0, 0, bitmap.width, bitmap.height)
    val dstRect = Rect(0, 0, widthPt, heightPt)
    page.canvas.drawBitmap(bitmap, srcRect, dstRect, bitmapPaint)
    document.finishPage(page)
  }

  override fun writeTo(outputFile: File) {
    FileOutputStream(outputFile).use { out ->
      document.writeTo(out)
    }
  }

  override fun close() {
    document.close()
  }
}

@ContributesBinding(AppScope::class)
class DefaultShareCleanFlattener
internal constructor(
  private val ioContext: CoroutineContext,
  private val pdfWriterFactory: () -> PdfDocumentWriter,
) : ShareCleanFlattener {

  @Inject
  constructor(@WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext) :
    this(ioContext = ioContext, pdfWriterFactory = ::AndroidPdfDocumentWriter)

  override fun flattenBitmap(
    source: Bitmap,
    regions: List<NormalizedRect>,
    watermark: WatermarkConfig?,
  ): Bitmap {
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
      ?: error("Failed to copy source bitmap for Share Clean flattening.")
    val canvas = Canvas(output)
    val width = output.width.toFloat()
    val height = output.height.toFloat()

    if (watermark != null) {
      drawDiagonalWatermark(canvas, width, height, watermark)
    }

    val redactionPaint = Paint().apply {
      color = Color.BLACK
      style = Paint.Style.FILL
      isAntiAlias = false
    }
    for (region in regions) {
      canvas.drawRect(
        RectF(
          region.left * width,
          region.top * height,
          region.right * width,
          region.bottom * height,
        ),
        redactionPaint,
      )
    }
    return output
  }

  override suspend fun exportCleanPng(
    source: Bitmap,
    regions: List<NormalizedRect>,
    outputFile: File,
    watermark: WatermarkConfig?,
  ) {
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      outputFile.parentFile?.mkdirs()
      val flattened = flattenBitmap(source, regions, watermark)
      try {
        val ok = FileOutputStream(outputFile).use { out ->
          flattened.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (!ok) {
          logcat(LogPriority.ERROR) { "Failed to compress flattened PNG: ${outputFile.name}" }
          outputFile.delete()
          throw IOException("Failed to compress flattened PNG to ${outputFile.path}")
        }
        logcat(LogPriority.INFO) {
          "Exported clean PNG: ${source.width}x${source.height}, regions=${regions.size}, " +
            "watermark=${watermark != null}, bytes=${outputFile.length()}, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
      } catch (e: CancellationException) {
        outputFile.delete()
        throw e
      } catch (e: IOException) {
        logcat(LogPriority.ERROR) { "Export clean PNG failed (${outputFile.name}): ${e.asLog()}" }
        outputFile.delete()
        throw e
      } finally {
        flattened.recycle()
      }
    }
  }

  override suspend fun exportCleanPdf(
    pageCount: Int,
    renderPage: suspend (pageNumber: Int) -> Bitmap,
    regionsByPage: Map<Int, List<NormalizedRect>>,
    outputFile: File,
    watermark: WatermarkConfig?,
    pageSizesPt: Map<Int, Pair<Int, Int>>,
  ) {
    require(pageCount >= 1) { "exportCleanPdf requires at least one page (got $pageCount)." }
    withContext(ioContext) {
      val startMark = TimeSource.Monotonic.markNow()
      outputFile.parentFile?.mkdirs()
      var totalRegions = 0
      pdfWriterFactory().use { writer ->
        try {
          for (pageNumber in 1..pageCount) {
            val pageRegions = regionsByPage[pageNumber].orEmpty()
            totalRegions += pageRegions.size
            val pageBitmap = renderPage(pageNumber)
            val flattened = try {
              flattenBitmap(pageBitmap, pageRegions, watermark)
            } finally {
              pageBitmap.recycle()
            }
            try {
              val explicitSize = pageSizesPt[pageNumber]?.takeIf { (w, h) -> w > 0 && h > 0 }
              val (pageWidthPt, pageHeightPt) =
                explicitSize ?: computePdfPagePoints(flattened.width, flattened.height)
              writer.addPage(pageNumber, pageWidthPt, pageHeightPt, flattened)
            } finally {
              flattened.recycle()
            }
          }
          writer.writeTo(outputFile)
          logcat(LogPriority.INFO) {
            "Exported clean PDF: pages=$pageCount, regions=$totalRegions, " +
              "watermark=${watermark != null}, bytes=${outputFile.length()}, " +
              "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
          }
        } catch (e: CancellationException) {
          outputFile.delete()
          throw e
        } catch (e: IOException) {
          logcat(LogPriority.ERROR) { "Export clean PDF failed (${outputFile.name}): ${e.asLog()}" }
          outputFile.delete()
          throw e
        }
      }
    }
  }

  private fun drawDiagonalWatermark(
    canvas: Canvas,
    width: Float,
    height: Float,
    watermark: WatermarkConfig,
  ) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.argb(watermark.alpha, 128, 128, 128)
      textSize = (minOf(width, height) * WATERMARK_TEXT_SCALE).coerceAtLeast(MIN_WATERMARK_TEXT_PX)
      textAlign = Paint.Align.CENTER
    }
    val diagonal = hypot(width.toDouble(), height.toDouble()).toFloat()
    val stepY = (paint.textSize * WATERMARK_ROW_SPACING).coerceAtLeast(1f)
    canvas.withRotation(WATERMARK_ANGLE_DEGREES, width / 2f, height / 2f) {
      var y = -diagonal / 2f
      while (y < diagonal * 1.5f) {
        drawText(watermark.text, width / 2f, y, paint)
        y += stepY
      }
    }
  }

  internal companion object {
    const val MAX_PDF_POINTS_LONG_EDGE = 842
    private const val DEFAULT_PAGE_WIDTH_PT = 595
    private const val DEFAULT_PAGE_HEIGHT_PT = 842
    private const val WATERMARK_TEXT_SCALE = 0.055f
    private const val MIN_WATERMARK_TEXT_PX = 18f
    private const val WATERMARK_ROW_SPACING = 3.2f
    private const val WATERMARK_ANGLE_DEGREES = -35f

    fun computePdfPagePoints(bitmapWidth: Int, bitmapHeight: Int): Pair<Int, Int> {
      if (bitmapWidth <= 0 || bitmapHeight <= 0) return DEFAULT_PAGE_WIDTH_PT to DEFAULT_PAGE_HEIGHT_PT
      val longest = maxOf(bitmapWidth, bitmapHeight)
      if (longest <= MAX_PDF_POINTS_LONG_EDGE) return bitmapWidth to bitmapHeight
      val scale = MAX_PDF_POINTS_LONG_EDGE.toFloat() / longest.toFloat()
      return (bitmapWidth * scale).toInt().coerceAtLeast(1) to
        (bitmapHeight * scale).toInt().coerceAtLeast(1)
    }
  }
}
