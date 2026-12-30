package dev.bongballe.features.files

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.Dimension
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** Cache-keyed request describing a file thumbnail preview to render off the main thread via Coil. */
data class FilePreviewRequest(
  val file: File,
  val kind: FileVisualKind,
  val lastModifiedEpochMillis: Long,
  val sizeBytes: Long,
  val sizeTier: String = DEFAULT_SIZE_TIER,
) {
  fun cacheKey(): String =
    "preview:${kind.name}:${file.absolutePath}:$lastModifiedEpochMillis:$sizeBytes:$sizeTier"

  companion object {
    const val DEFAULT_SIZE_TIER = "compact"
  }
}

class FilePreviewKeyer : Keyer<FilePreviewRequest> {
  override fun key(data: FilePreviewRequest, options: Options): String = data.cacheKey()
}

/**
 * Coil [Fetcher] that renders miniature local previews for PDFs, videos, DOCX, HTML, and text files
 * strictly on-device on the injected IO context.
 */
class FileThumbnailFetcher(
  private val request: FilePreviewRequest,
  private val options: Options,
  private val ioContext: CoroutineContext,
) : Fetcher {

  override suspend fun fetch(): FetchResult? = withContext(ioContext) {
    if (!request.file.isFile) return@withContext null
    val targetPx = resolveTargetSizePx(options)
    val bitmap = when (request.kind) {
      FileVisualKind.PDF -> FilePreviewRenderer.renderPdfThumbnail(request.file, targetPx)
      FileVisualKind.VIDEO -> FilePreviewRenderer.renderVideoThumbnail(request.file, targetPx)
      FileVisualKind.DOCX -> FilePreviewRenderer.renderDocxThumbnail(request.file, targetPx)
      FileVisualKind.HTML -> FilePreviewRenderer.renderHtmlThumbnail(request.file, targetPx)
      FileVisualKind.TEXT -> FilePreviewRenderer.renderTextThumbnail(request.file, targetPx)
      FileVisualKind.IMAGE,
      FileVisualKind.AUDIO,
      FileVisualKind.ARCHIVE,
      FileVisualKind.OTHER,
      -> null
    } ?: return@withContext null

    ImageFetchResult(
      image = bitmap.asImage(),
      isSampled = true,
      dataSource = DataSource.DISK,
    )
  }

  private fun resolveTargetSizePx(options: Options): Int {
    val width = (options.size.width as? Dimension.Pixels)?.px ?: DEFAULT_THUMBNAIL_PX
    val height = (options.size.height as? Dimension.Pixels)?.px ?: DEFAULT_THUMBNAIL_PX
    return maxOf(width, height).coerceIn(MIN_THUMBNAIL_PX, MAX_THUMBNAIL_PX)
  }

  @Inject
  class Factory(@WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext) :
    Fetcher.Factory<FilePreviewRequest> {
    override fun create(
      data: FilePreviewRequest,
      options: Options,
      imageLoader: ImageLoader,
    ): Fetcher? = if (data.kind.supportsThumbnailPreview && data.kind != FileVisualKind.IMAGE) {
      FileThumbnailFetcher(request = data, options = options, ioContext = ioContext)
    } else {
      null
    }
  }

  private companion object {
    const val MIN_THUMBNAIL_PX = 96
    const val DEFAULT_THUMBNAIL_PX = 256
    const val MAX_THUMBNAIL_PX = 512
  }
}

internal object FilePreviewRenderer {
  private const val MAX_PREVIEW_CHARS = 600
  private const val MAX_TEXT_READ_BYTES = 2 * 1024
  private const val MAX_HTML_READ_BYTES = 8 * 1024
  private const val MAX_PDF_ASPECT_SCALE = 2f
  private const val MAX_PDF_DIMENSION_PX = 1024
  private const val DOCX_ACCENT_COLOR = 0xFF2563EB.toInt()
  private const val HTML_ACCENT_COLOR = 0xFFD97706.toInt()
  private const val TEXT_ACCENT_COLOR = 0xFF64748B.toInt()
  private const val BODY_TEXT_COLOR = 0xFF334155.toInt()
  private const val TITLE_TEXT_COLOR = 0xFF0F172A.toInt()
  private const val RULE_LINE_COLOR = 0xFFE2E8F0.toInt()

  private val SCRIPT_STYLE_REGEX = Regex("(?is)<(script|style)\\b[^>]*>.*?</\\1>")
  private val BLOCK_TAG_REGEX = Regex("(?i)</?(p|div|br|h[1-6]|li|tr|section|article|header|footer|title)\\b[^>]*>")
  private val ANY_TAG_REGEX = Regex("(?s)<[^>]+>")
  private val MULTI_BLANK_REGEX = Regex("[ \\t]+")
  private val MULTI_NEWLINE_REGEX = Regex("\\n{2,}")

  internal data class RenderSize(val width: Int, val height: Int)

  internal fun computePdfRenderSize(
    pageWidth: Int,
    pageHeight: Int,
    targetMinSidePx: Int,
  ): RenderSize {
    val safeW = pageWidth.coerceAtLeast(1)
    val safeH = pageHeight.coerceAtLeast(1)
    val minSide = minOf(safeW, safeH).toFloat()
    val maxSide = maxOf(safeW, safeH).toFloat()
    val maxAllowedSide = (targetMinSidePx * MAX_PDF_ASPECT_SCALE).coerceAtMost(MAX_PDF_DIMENSION_PX.toFloat())
    val scale = minOf(targetMinSidePx.toFloat() / minSide, maxAllowedSide / maxSide)
    return RenderSize(
      width = (safeW * scale).roundToInt().coerceAtLeast(1),
      height = (safeH * scale).roundToInt().coerceAtLeast(1),
    )
  }

  fun renderPdfThumbnail(file: File, targetMaxPx: Int): Bitmap? = try {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
      PdfRenderer(fd).use { renderer ->
        if (renderer.pageCount <= 0) return null
        renderer.openPage(0).use { page ->
          val renderSize = computePdfRenderSize(page.width, page.height, targetMaxPx)
          val bitmap = createBitmap(renderSize.width, renderSize.height)
          Canvas(bitmap).drawColor(Color.WHITE)
          page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
          bitmap
        }
      }
    }
  } catch (e: IOException) {
    logcat(LogPriority.DEBUG) { "PDF thumbnail render failed for ${file.name}: ${e.asLog()}" }
    null
  } catch (e: SecurityException) {
    logcat(LogPriority.DEBUG) { "PDF thumbnail denied (encrypted/protected) for ${file.name}: ${e.asLog()}" }
    null
  }

  @Suppress("TooGenericExceptionCaught")
  fun renderVideoThumbnail(file: File, targetMaxPx: Int): Bitmap? = try {
    MediaMetadataRetriever().use { retriever ->
      retriever.setDataSource(file.path)
      retriever.getScaledFrameAtTime(
        -1L,
        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        targetMaxPx,
        targetMaxPx,
      )
    }
  } catch (e: IOException) {
    logcat(LogPriority.DEBUG) { "Video thumbnail I/O failed for ${file.name}: ${e.asLog()}" }
    null
  } catch (e: RuntimeException) {
    logcat(LogPriority.DEBUG) { "Video thumbnail decode failed for ${file.name}: ${e.asLog()}" }
    null
  }

  fun renderDocxThumbnail(file: File, targetMaxPx: Int): Bitmap? {
    val snippet = extractDocxSnippet(file) ?: return null
    return renderTextPagePreview(snippet, DOCX_ACCENT_COLOR, targetMaxPx)
  }

  fun renderHtmlThumbnail(file: File, targetMaxPx: Int): Bitmap? {
    val raw = readLeadingUtf8(file, MAX_HTML_READ_BYTES) ?: return null
    val snippet = stripHtmlToPreviewText(raw)
    return renderTextPagePreview(snippet, HTML_ACCENT_COLOR, targetMaxPx)
  }

  fun renderTextThumbnail(file: File, targetMaxPx: Int): Bitmap? {
    val raw = readLeadingUtf8(file, MAX_TEXT_READ_BYTES)?.take(MAX_PREVIEW_CHARS) ?: return null
    return renderTextPagePreview(raw, TEXT_ACCENT_COLOR, targetMaxPx)
  }

  internal fun extractDocxSnippet(file: File): String? = try {
    ZipFile(file).use { zip ->
      val entry = zip.getEntry("word/document.xml") ?: return null
      zip.getInputStream(entry).use { stream ->
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(stream, "UTF-8")
        val builder = StringBuilder()
        var inTextNode = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && builder.length < MAX_PREVIEW_CHARS) {
          when (event) {
            XmlPullParser.START_TAG -> {
              val tagName = parser.name?.substringAfter(':')
              when (tagName) {
                "t" -> inTextNode = true
                "br", "cr" -> builder.append('\n')
                "tab" -> builder.append(' ')
              }
            }
            XmlPullParser.TEXT -> {
              if (inTextNode) {
                val remaining = MAX_PREVIEW_CHARS - builder.length
                if (remaining > 0) {
                  builder.append(parser.text.take(remaining))
                }
              }
            }
            XmlPullParser.END_TAG -> {
              val tagName = parser.name?.substringAfter(':')
              when (tagName) {
                "t" -> inTextNode = false
                "p" -> if (builder.isNotEmpty() && !builder.endsWith("\n")) builder.append('\n')
              }
            }
          }
          event = parser.next()
        }
        builder.toString().trim().takeIf { it.isNotEmpty() }
      }
    }
  } catch (e: IOException) {
    logcat(LogPriority.DEBUG) { "DOCX thumbnail read failed for ${file.name}: ${e.asLog()}" }
    null
  } catch (e: XmlPullParserException) {
    logcat(LogPriority.DEBUG) { "DOCX thumbnail XML parse failed for ${file.name}: ${e.asLog()}" }
    null
  }

  internal fun stripHtmlToPreviewText(rawHtml: String): String {
    val withoutScripts = SCRIPT_STYLE_REGEX.replace(rawHtml, " ")
    val withBreaks = BLOCK_TAG_REGEX.replace(withoutScripts, "\n")
    val withoutTags = ANY_TAG_REGEX.replace(withBreaks, " ")
    val decoded = withoutTags
      .replace("&nbsp;", " ")
      .replace("&amp;", "&")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&apos;", "'")
    val normalizedLines = decoded.lines()
      .map { MULTI_BLANK_REGEX.replace(it, " ").trim() }
      .filter { it.isNotEmpty() }
      .joinToString("\n")
    return MULTI_NEWLINE_REGEX.replace(normalizedLines, "\n").take(MAX_PREVIEW_CHARS).trim()
  }

  internal fun renderTextPagePreview(
    text: String,
    accentColor: Int,
    targetMaxPx: Int,
  ): Bitmap? {
    val cleaned = text.trim()
    if (cleaned.isEmpty()) return null

    val widthPx = targetMaxPx.coerceAtLeast(96)
    val heightPx = widthPx
    val bitmap = createBitmap(widthPx, heightPx)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)

    val stripeHeight = (heightPx * 0.06f).coerceAtLeast(4f)
    val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
    canvas.drawRect(0f, 0f, widthPx.toFloat(), stripeHeight, stripePaint)

    val padX = widthPx * 0.10f
    val textWidth = (widthPx - padX * 2f).roundToInt().coerceAtLeast(16)
    val firstLineEnd = cleaned.indexOf('\n')
    val titleText = if (firstLineEnd > 0) cleaned.substring(0, firstLineEnd).trim() else cleaned
    val bodyText = if (firstLineEnd > 0) cleaned.substring(firstLineEnd + 1).trim() else ""

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      color = TITLE_TEXT_COLOR
      textSize = (widthPx * 0.095f).coerceAtLeast(8f)
      isFakeBoldText = true
    }
    var yOffset = stripeHeight + heightPx * 0.08f
    val titleLayout = StaticLayout.Builder
      .obtain(titleText, 0, titleText.length, titlePaint, textWidth)
      .setAlignment(Layout.Alignment.ALIGN_NORMAL)
      .setMaxLines(2)
      .setIncludePad(false)
      .build()
    canvas.withTranslation(padX, yOffset) {
      titleLayout.draw(this)
    }
    yOffset += titleLayout.height + heightPx * 0.05f

    val rulePaint = Paint().apply {
      color = RULE_LINE_COLOR
      strokeWidth = (heightPx * 0.01f).coerceAtLeast(1f)
    }
    canvas.drawLine(padX, yOffset, widthPx - padX, yOffset, rulePaint)
    yOffset += heightPx * 0.05f

    if (bodyText.isNotEmpty() && yOffset < heightPx * 0.92f) {
      val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BODY_TEXT_COLOR
        textSize = (widthPx * 0.072f).coerceAtLeast(6f)
      }
      val bodyLayout = StaticLayout.Builder
        .obtain(bodyText, 0, bodyText.length, bodyPaint, textWidth)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(1f, 1.15f)
        .setMaxLines(12)
        .setIncludePad(false)
        .build()
      canvas.withClip(padX, yOffset, widthPx - padX, heightPx - heightPx * 0.06f) {
        withTranslation(padX, yOffset) {
          bodyLayout.draw(this)
        }
      }
    }
    return bitmap
  }

  private fun readLeadingUtf8(file: File, maxBytes: Int): String? = try {
    FileInputStream(file).use { input ->
      val buffer = ByteArray(maxBytes)
      val read = input.read(buffer)
      if (read <= 0) return null
      String(buffer, 0, read, Charsets.UTF_8)
    }
  } catch (e: IOException) {
    logcat(LogPriority.DEBUG) { "Text thumbnail read failed for ${file.name}: ${e.asLog()}" }
    null
  }
}
