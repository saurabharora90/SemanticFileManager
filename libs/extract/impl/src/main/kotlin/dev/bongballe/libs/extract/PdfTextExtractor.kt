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
import java.io.File
import java.io.FileNotFoundException
import logcat.LogPriority
import logcat.logcat

internal interface PdfDocumentBackend {
  fun pageCount(file: File): Int
  suspend fun extractPages(
    file: File,
    pageRange: IntRange?,
    ocrRecognizer: OcrRecognizer,
    ocrEnabled: Boolean = true,
  ): List<DocumentPage>

  suspend fun renderAndOcrPage(
    file: File,
    pageNumber: Int,
    ocrRecognizer: OcrRecognizer,
  ): DocumentPage?
}

internal object AndroidPdfDocumentBackend : PdfDocumentBackend {
  private const val MIN_S_EXTENSION = 13

  override fun pageCount(file: File): Int =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      PdfRenderer(fd).use { it.pageCount }
    }

  override suspend fun extractPages(
    file: File,
    pageRange: IntRange?,
    ocrRecognizer: OcrRecognizer,
    ocrEnabled: Boolean,
  ): List<DocumentPage> =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        logcat(LogPriority.DEBUG) {
          "PDF extract via PdfRenderer (API 35+): ${file.name}, range=$pageRange, ocrEnabled=$ocrEnabled"
        }
        extractPagesV(fd, pageRange, ocrRecognizer, ocrEnabled)
      } else if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= MIN_S_EXTENSION) {
        logcat(LogPriority.DEBUG) {
          "PDF extract via PdfRendererPreV (S-ext >= 13): ${file.name}, range=$pageRange, ocrEnabled=$ocrEnabled"
        }
        extractPagesPreV(fd, pageRange, ocrRecognizer, ocrEnabled)
      } else {
        logcat(LogPriority.DEBUG) {
          "PDF extract via Render+OCR fallback: ${file.name}, range=$pageRange, ocrEnabled=$ocrEnabled"
        }
        // On API 31-34 without SDK Extension S >= 13, fall back to rendering + bundled OCR.
        extractPagesViaRenderOcr(fd, pageRange, ocrRecognizer, ocrEnabled)
      }
    }

  override suspend fun renderAndOcrPage(
    file: File,
    pageNumber: Int,
    ocrRecognizer: OcrRecognizer,
  ): DocumentPage? =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      PdfRenderer(fd).use { renderer ->
        if (pageNumber !in 1..renderer.pageCount) return@use null
        renderer.openPage(pageNumber - 1).use { page ->
          ocrPdfPage(pageNumber, page.width, page.height, ocrRecognizer, allowScriptFallback = true) { bitmap ->
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
          }
        }
      }
    }

  private suspend fun extractPagesViaRenderOcr(
    fd: ParcelFileDescriptor,
    pageRange: IntRange?,
    ocrRecognizer: OcrRecognizer,
    ocrEnabled: Boolean,
  ): List<DocumentPage> =
    PdfRenderer(fd).use { renderer ->
      val numbers = PdfTextExtractor.clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        if (!ocrEnabled) {
          logcat(LogPriority.DEBUG) { "Skipping PDF render+OCR on page $pageNumber because ocrEnabled=false" }
          DocumentPage(pageNumber = pageNumber, text = "")
        } else {
          renderer.openPage(pageNumber - 1).use { page ->
            ocrPdfPage(pageNumber, page.width, page.height, ocrRecognizer, allowScriptFallback = false) { bitmap ->
              page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
          }
        }
      }
    }

  @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
  private suspend fun extractPagesV(
    fd: ParcelFileDescriptor,
    pageRange: IntRange?,
    ocrRecognizer: OcrRecognizer,
    ocrEnabled: Boolean,
  ): List<DocumentPage> =
    PdfRenderer(fd).use { renderer ->
      val numbers = PdfTextExtractor.clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val nativeText = page.textContents.joinToString("\n") { it.text }
          if (nativeText.isNotBlank()) {
            DocumentPage(pageNumber = pageNumber, text = nativeText)
          } else if (!ocrEnabled) {
            logcat(LogPriority.DEBUG) { "PDF page $pageNumber has blank native text; OCR disabled" }
            DocumentPage(pageNumber = pageNumber, text = "")
          } else {
            logcat(LogPriority.DEBUG) { "PDF page $pageNumber has blank native text; falling back to OCR" }
            ocrPdfPage(pageNumber, page.width, page.height, ocrRecognizer, allowScriptFallback = false) { bitmap ->
              page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
          }
        }
      }
    }

  @RequiresExtension(extension = Build.VERSION_CODES.S, version = MIN_S_EXTENSION)
  private suspend fun extractPagesPreV(
    fd: ParcelFileDescriptor,
    pageRange: IntRange?,
    ocrRecognizer: OcrRecognizer,
    ocrEnabled: Boolean,
  ): List<DocumentPage> =
    PdfRendererPreV(fd).use { renderer ->
      val numbers = PdfTextExtractor.clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val nativeText = page.textContents.joinToString("\n") { it.text }
          if (nativeText.isNotBlank()) {
            DocumentPage(pageNumber = pageNumber, text = nativeText)
          } else if (!ocrEnabled) {
            logcat(LogPriority.DEBUG) { "PDF page $pageNumber has blank native text; OCR disabled" }
            DocumentPage(pageNumber = pageNumber, text = "")
          } else {
            logcat(LogPriority.DEBUG) { "PDF page $pageNumber has blank native text; falling back to OCR" }
            val params = RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).build()
            ocrPdfPage(pageNumber, page.width, page.height, ocrRecognizer, allowScriptFallback = false) { bitmap ->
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
    ocrRecognizer: OcrRecognizer,
    allowScriptFallback: Boolean,
    renderInto: (Bitmap) -> Unit,
  ): DocumentPage {
    val (width, height) = PdfTextExtractor.computeRenderDimensions(pageWidth, pageHeight)
    if (width <= 0 || height <= 0) {
      logcat(LogPriority.WARN) {
        "Invalid PDF page $pageNumber dimensions: raw=${pageWidth}x$pageHeight, rendered=${width}x$height"
      }
      return DocumentPage(pageNumber = pageNumber, text = "")
    }
    val bitmap = createBitmap(width, height)
    var handedOff = false
    try {
      Canvas(bitmap).drawColor(Color.WHITE)
      renderInto(bitmap)
      handedOff = true
    } finally {
      if (!handedOff) {
        bitmap.recycle()
      }
    }
    val ocr = ocrRecognizer.recognize(
      bitmap = bitmap,
      allowScriptFallback = allowScriptFallback,
      recycleBitmap = true,
    )
    return DocumentPage(pageNumber = pageNumber, text = ocr.text, textBoxes = ocr.textBoxes)
  }
}

/**
 * Extracts text from PDFs with automatic scanned-page OCR fallback and on-demand Share Clean
 * layout/box extraction for digital PDFs.
 */
internal class PdfTextExtractor(
  private val ocrRecognizer: OcrRecognizer,
  private val backend: PdfDocumentBackend = AndroidPdfDocumentBackend,
) {

  fun pageCount(file: File): Int {
    ensureFileExists(file)
    return backend.pageCount(file)
  }

  suspend fun extractPages(
    file: File,
    pageRange: IntRange? = null,
    ocrEnabled: Boolean = true,
  ): List<DocumentPage> {
    ensureFileExists(file)
    return backend.extractPages(file, pageRange, ocrRecognizer, ocrEnabled)
  }

  suspend fun extractPageLayoutForRedaction(file: File, pageNumber: Int): DocumentPage? {
    ensureFileExists(file)
    return backend.renderAndOcrPage(file, pageNumber, ocrRecognizer)
  }

  private fun ensureFileExists(file: File) {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
  }

  internal companion object {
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
      val targetScale = minOf(2.0f, maxDimensionPx.toFloat() / longest.toFloat())
      val width = (pageWidth * targetScale).toInt().coerceAtLeast(1)
      val height = (pageHeight * targetScale).toInt().coerceAtLeast(1)
      return width to height
    }
  }
}
