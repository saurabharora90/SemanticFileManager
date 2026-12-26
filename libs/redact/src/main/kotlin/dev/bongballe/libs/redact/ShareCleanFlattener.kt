package dev.bongballe.libs.redact

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.NormalizedRect
import dev.zacsweers.metro.Inject
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

/**
 * Permanently flattens redactions and optional diagonal watermarks directly into output pixels.
 * Exported PNGs have no EXIF metadata, and exported PDFs contain only rasterized page bitmaps
 * with zero hidden text layers or annotations.
 */
@Inject
class ShareCleanFlattener(@WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext) {

  fun flattenBitmap(
    source: Bitmap,
    regions: List<NormalizedRect>,
    watermark: WatermarkConfig? = null,
  ): Bitmap {
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(output)
    val width = output.width.toFloat()
    val height = output.height.toFloat()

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

    if (watermark != null) {
      drawDiagonalWatermark(canvas, width, height, watermark)
    }
    return output
  }

  suspend fun exportCleanImage(
    source: Bitmap,
    regions: List<NormalizedRect>,
    watermark: WatermarkConfig?,
    outputFile: File,
  ): File =
    withContext(ioContext) {
      val flattened = flattenBitmap(source, regions, watermark)
      try {
        outputFile.parentFile?.mkdirs()
        outputFile.outputStream().buffered().use { out ->
          flattened.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        outputFile
      } finally {
        flattened.recycle()
      }
    }

  suspend fun exportCleanPdf(
    pages: List<Bitmap>,
    regionsByPageNumber: Map<Int, List<NormalizedRect>>,
    watermark: WatermarkConfig?,
    outputFile: File,
  ): File =
    withContext(ioContext) {
      val document = PdfDocument()
      try {
        pages.forEachIndexed { index, bitmap ->
          val pageNumber = index + 1
          val flattened = flattenBitmap(
            source = bitmap,
            regions = regionsByPageNumber[pageNumber].orEmpty(),
            watermark = watermark,
          )
          try {
            val pageInfo = PdfDocument.PageInfo.Builder(flattened.width, flattened.height, pageNumber).create()
            val page = document.startPage(pageInfo)
            page.canvas.drawBitmap(flattened, 0f, 0f, null)
            document.finishPage(page)
          } finally {
            flattened.recycle()
          }
        }
        outputFile.parentFile?.mkdirs()
        outputFile.outputStream().buffered().use { out ->
          document.writeTo(out)
        }
        outputFile
      } finally {
        document.close()
      }
    }

  private fun drawDiagonalWatermark(
    canvas: Canvas,
    width: Float,
    height: Float,
    watermark: WatermarkConfig,
  ) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.argb(watermark.alpha, 120, 120, 120)
      textSize = (minOf(width, height) * 0.045f).coerceAtLeast(18f)
      textAlign = Paint.Align.CENTER
    }
    canvas.save()
    canvas.rotate(-35f, width / 2f, height / 2f)
    val stepY = (paint.textSize * 4.5f).coerceAtLeast(120f)
    var y = -height * 0.25f
    while (y < height * 1.25f) {
      canvas.drawText(watermark.text, width / 2f, y, paint)
      y += stepY
    }
    canvas.restore()
  }
}
