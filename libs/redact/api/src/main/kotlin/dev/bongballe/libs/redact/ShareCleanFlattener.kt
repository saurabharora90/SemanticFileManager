package dev.bongballe.libs.redact

import android.graphics.Bitmap
import dev.bongballe.libs.model.NormalizedRect
import java.io.File

/**
 * Permanently flattens redactions and optional diagonal watermarks directly into output pixels.
 * Exported PNGs have zero EXIF metadata, and exported PDFs contain only rasterized page bitmaps
 * with zero hidden text layers or annotations.
 */
interface ShareCleanFlattener {
  fun flattenBitmap(
    source: Bitmap,
    regions: List<NormalizedRect>,
    watermark: WatermarkConfig? = null,
  ): Bitmap

  suspend fun exportCleanPng(
    source: Bitmap,
    regions: List<NormalizedRect>,
    outputFile: File,
    watermark: WatermarkConfig? = null,
  )

  /**
   * Streams pages one at a time via [renderPage] (1-based page numbers `1..pageCount`) so
   * multi-page PDF exports keep peak bitmap RAM bounded to a single page.
   */
  suspend fun exportCleanPdf(
    pageCount: Int,
    renderPage: suspend (pageNumber: Int) -> Bitmap,
    regionsByPage: Map<Int, List<NormalizedRect>>,
    outputFile: File,
    watermark: WatermarkConfig? = null,
    pageSizesPt: Map<Int, Pair<Int, Int>> = emptyMap(),
  )
}
