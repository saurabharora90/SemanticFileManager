package dev.bongballe.libs.extract

import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import dev.bongballe.libs.model.DocumentPage
import java.io.File
import java.io.FileNotFoundException

internal interface PdfDocumentBackend {
  fun pageCount(file: File): Int
  fun extractPages(file: File, pageRange: IntRange?): List<DocumentPage>
}

internal object AndroidPdfDocumentBackend : PdfDocumentBackend {
  private const val MIN_S_EXTENSION = 13

  override fun pageCount(file: File): Int =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      PdfRenderer(fd).use { it.pageCount }
    }

  override fun extractPages(file: File, pageRange: IntRange?): List<DocumentPage> =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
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

  @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
  private fun extractPagesV(fd: ParcelFileDescriptor, pageRange: IntRange?): List<DocumentPage> =
    PdfRenderer(fd).use { renderer ->
      val numbers = PdfTextExtractor.clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val text = page.textContents.joinToString("\n") { it.text }
          DocumentPage(pageNumber = pageNumber, text = text)
        }
      }
    }

  @RequiresExtension(extension = Build.VERSION_CODES.S, version = MIN_S_EXTENSION)
  private fun extractPagesPreV(fd: ParcelFileDescriptor, pageRange: IntRange?): List<DocumentPage> =
    PdfRendererPreV(fd).use { renderer ->
      val numbers = PdfTextExtractor.clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val text = page.textContents.joinToString("\n") { it.text }
          DocumentPage(pageNumber = pageNumber, text = text)
        }
      }
    }
}

/**
 * Extracts text from PDFs with a text layer using [PdfRenderer] on Android 15+ (API 35+) and
 * [PdfRendererPreV] on Android 12-14 (API 31-34, SDK Extension S >= 13).
 *
 * [pageCount] always uses standard [PdfRenderer] (API 21+) so it works across all Android 12+
 * devices regardless of SDK Extension level.
 */
internal class PdfTextExtractor(private val backend: PdfDocumentBackend = AndroidPdfDocumentBackend) {

  fun pageCount(file: File): Int {
    ensureFileExists(file)
    return backend.pageCount(file)
  }

  fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
    ensureFileExists(file)
    return backend.extractPages(file, pageRange)
  }

  private fun ensureFileExists(file: File) {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
  }

  internal companion object {
    fun clampPageRange(totalPages: Int, requested: IntRange?): IntRange {
      if (totalPages <= 0) return IntRange.EMPTY
      if (requested == null) return 1..totalPages
      if (requested.isEmpty()) return IntRange.EMPTY
      val start = maxOf(requested.first, 1)
      val end = minOf(requested.last, totalPages)
      return if (start <= end) start..end else IntRange.EMPTY
    }
  }
}
