package dev.bongballe.libs.extract

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.RenderParams
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import androidx.core.graphics.createBitmap
import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException

/**
 * Extracts text from PDFs using [PdfRenderer] on Android 15+ (API 35+) and [PdfRendererPreV] on
 * Android 12-14 (API 31-34, SDK Extension S >= 13).
 *
 * When a page has an empty embedded text layer (e.g., a scanned PDF), renders the page to a bounded
 * bitmap and falls back to [OcrRecognizer] to recover text and bounding boxes.
 */
@Inject
internal class PdfTextExtractor(private val ocrRecognizer: OcrRecognizer) {

  fun pageCount(file: File): Int {
    ensureFileExists(file)
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        pageCountV(fd)
      } else if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= MIN_S_EXTENSION) {
        pageCountPreV(fd)
      } else {
        throw UnsupportedOperationException(
          "PDF text extraction requires Android 15+ or SDK Extension S >= $MIN_S_EXTENSION.",
        )
      }
    }
  }

  suspend fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    ensureFileExists(file)
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        extractPagesV(fd, pageRange)
      } else if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= MIN_S_EXTENSION) {
        extractPagesPreV(fd, pageRange)
      } else {
        throw UnsupportedOperationException(
          "PDF text extraction requires Android 15+ or SDK Extension S >= $MIN_S_EXTENSION.",
        )
      }
    }
  }

  @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
  private fun pageCountV(fd: ParcelFileDescriptor): Int = PdfRenderer(fd).use { it.pageCount }

  @RequiresExtension(extension = Build.VERSION_CODES.S, version = MIN_S_EXTENSION)
  private fun pageCountPreV(fd: ParcelFileDescriptor): Int = PdfRendererPreV(fd).use { it.pageCount }

  @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
  private suspend fun extractPagesV(fd: ParcelFileDescriptor, pageRange: IntRange?): List<DocumentPage> =
    PdfRenderer(fd).use { renderer ->
      val numbers = clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val nativeText = page.textContents.joinToString("\n") { it.text }
          if (nativeText.isNotBlank()) {
            DocumentPage(pageNumber = pageNumber, text = nativeText)
          } else {
            ocrPdfPage(pageNumber, page.width, page.height) { bitmap ->
              page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
          }
        }
      }
    }

  @RequiresExtension(extension = Build.VERSION_CODES.S, version = MIN_S_EXTENSION)
  private suspend fun extractPagesPreV(fd: ParcelFileDescriptor, pageRange: IntRange?): List<DocumentPage> =
    PdfRendererPreV(fd).use { renderer ->
      val numbers = clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val nativeText = page.textContents.joinToString("\n") { it.text }
          if (nativeText.isNotBlank()) {
            DocumentPage(pageNumber = pageNumber, text = nativeText)
          } else {
            val params = RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).build()
            ocrPdfPage(pageNumber, page.width, page.height) { bitmap ->
              page.render(bitmap, null, null, params)
            }
          }
        }
      }
    }

  private suspend fun ocrPdfPage(
    pageNumber: Int,
    pageWidth: Int,
    pageHeight: Int,
    renderInto: (Bitmap) -> Unit,
  ): DocumentPage {
    val (width, height) = computeRenderDimensions(pageWidth, pageHeight, MAX_PDF_OCR_DIMENSION_PX)
    if (width <= 0 || height <= 0) {
      return DocumentPage(pageNumber = pageNumber, text = "")
    }
    val bitmap = createBitmap(width, height)
    return try {
      Canvas(bitmap).drawColor(Color.WHITE)
      renderInto(bitmap)
      val ocr = ocrRecognizer.recognize(bitmap)
      DocumentPage(pageNumber = pageNumber, text = ocr.text, textBoxes = ocr.textBoxes)
    } finally {
      bitmap.recycle()
    }
  }

  private fun ensureFileExists(file: File) {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
  }

  internal companion object {
    private const val MIN_S_EXTENSION = 13
    const val MAX_PDF_OCR_DIMENSION_PX = 2048

    fun clampPageRange(totalPages: Int, requested: IntRange?): IntRange {
      if (totalPages <= 0) return IntRange.EMPTY
      if (requested == null) return 1..totalPages
      if (requested.isEmpty()) return IntRange.EMPTY
      val start = maxOf(requested.first, 1)
      val end = minOf(requested.last, totalPages)
      return if (start <= end) start..end else IntRange.EMPTY
    }

    fun computeRenderDimensions(
      pageWidth: Int,
      pageHeight: Int,
      maxDimensionPx: Int = MAX_PDF_OCR_DIMENSION_PX,
    ): Pair<Int, Int> {
      if (pageWidth <= 0 || pageHeight <= 0 || maxDimensionPx <= 0) return 0 to 0
      val longest = maxOf(pageWidth, pageHeight)
      // Upscale standard 72-dpi PDF points (~612x792) up to ~2x for crisp OCR while capping at maxDimensionPx.
      val targetScale = minOf(2.0f, maxDimensionPx.toFloat() / longest.toFloat())
      val width = (pageWidth * targetScale).toInt().coerceAtLeast(1)
      val height = (pageHeight * targetScale).toInt().coerceAtLeast(1)
      return width to height
    }
  }
}
