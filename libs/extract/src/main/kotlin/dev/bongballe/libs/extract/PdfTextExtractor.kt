package dev.bongballe.libs.extract

import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import dev.bongballe.libs.model.DocumentPage
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException

/**
 * Extracts text from PDFs with a text layer using [PdfRenderer] on Android 15+ (API 35+) and
 * [PdfRendererPreV] on Android 12-14 (API 31-34, SDK Extension S >= 13).
 *
 * Scanned PDFs without an embedded text layer yield blank pages.
 */
@Inject
internal class PdfTextExtractor {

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

  fun extractPages(file: File, pageRange: IntRange? = null): List<DocumentPage> {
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
  private fun extractPagesV(fd: ParcelFileDescriptor, pageRange: IntRange?): List<DocumentPage> =
    PdfRenderer(fd).use { renderer ->
      val numbers = clampPageRange(renderer.pageCount, pageRange)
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
      val numbers = clampPageRange(renderer.pageCount, pageRange)
      numbers.map { pageNumber ->
        renderer.openPage(pageNumber - 1).use { page ->
          val text = page.textContents.joinToString("\n") { it.text }
          DocumentPage(pageNumber = pageNumber, text = text)
        }
      }
    }

  private fun ensureFileExists(file: File) {
    if (!file.isFile) {
      throw FileNotFoundException("File not found: ${file.path}")
    }
  }

  internal companion object {
    private const val MIN_S_EXTENSION = 13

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
