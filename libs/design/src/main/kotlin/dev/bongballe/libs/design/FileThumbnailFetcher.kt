package dev.bongballe.libs.design

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import android.util.Xml
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.Dimension
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
  override fun key(data: FilePreviewRequest, options: Options): String =
    "${data.cacheKey()}:${FileThumbnailFetcher.resolveTargetSizePx(options)}"
}

/**
 * Coil [Fetcher] that renders miniature local previews for images, PDFs, videos, DOCX, HTML, and
 * text files strictly on-device with persistent disk caching (for synthesized non-image previews),
 * negative caching for corrupt files, and bounded render concurrency.
 */
class FileThumbnailFetcher(
  private val request: FilePreviewRequest,
  private val options: Options,
  internal val renderContext: CoroutineContext,
  private val diskIoContext: CoroutineContext,
  private val diskCache: DiskCache? = null,
  private val enqueueDiskWrite: ((DiskCache, String, String, Bitmap) -> Unit)? = null,
  private val failedKeysCache: LruCache<String, Boolean>? = null,
) : Fetcher {

  override suspend fun fetch(): FetchResult? {
    val targetPx = resolveTargetSizePx(options)
    val baseDiskKey = options.diskCacheKey ?: request.cacheKey()
    val diskKey = if (baseDiskKey.endsWith(":$targetPx")) baseDiskKey else "$baseDiskKey:$targetPx"

    if (failedKeysCache?.get(diskKey) == true) {
      return null
    }

    val cache = diskCache
    val useDiskCache = request.kind != FileVisualKind.IMAGE && cache != null
    if (useDiskCache && options.diskCachePolicy.readEnabled) {
      val snapshot = withContext(diskIoContext) { openDiskCacheSnapshot(cache, diskKey) }
      if (snapshot != null) {
        var handedOff = false
        try {
          val source = ImageSource(
            file = snapshot.data,
            fileSystem = cache.fileSystem,
            diskCacheKey = diskKey,
            closeable = snapshot,
          )
          handedOff = true
          return SourceFetchResult(
            source = source,
            mimeType = MIME_WEBP,
            dataSource = DataSource.DISK,
          )
        } finally {
          if (!handedOff) snapshot.close()
        }
      }
    }

    var renderMs = 0L
    var sourceFileExists = false
    val bitmap = withContext(renderContext) {
      coroutineContext.ensureActive()
      sourceFileExists = request.file.isFile
      if (!sourceFileExists) return@withContext null
      val renderStart = TimeSource.Monotonic.markNow()
      val rendered = when (request.kind) {
        FileVisualKind.IMAGE -> FilePreviewRenderer.renderImageThumbnail(request.file, targetPx)
        FileVisualKind.PDF -> FilePreviewRenderer.renderPdfThumbnail(request.file, targetPx)
        FileVisualKind.VIDEO -> FilePreviewRenderer.renderVideoThumbnail(request.file, targetPx)
        FileVisualKind.DOCX -> FilePreviewRenderer.renderDocxThumbnail(request.file, targetPx)
        FileVisualKind.HTML -> FilePreviewRenderer.renderHtmlThumbnail(request.file, targetPx)
        FileVisualKind.TEXT -> FilePreviewRenderer.renderTextThumbnail(request.file, targetPx)
        FileVisualKind.DOCUMENT,
        FileVisualKind.AUDIO,
        FileVisualKind.ARCHIVE,
        FileVisualKind.OTHER,
        -> null
      }
      renderMs = renderStart.elapsedNow().inWholeMilliseconds
      rendered
    }
    if (bitmap == null) {
      if (failedKeysCache != null && sourceFileExists) {
        failedKeysCache.put(diskKey, true)
      }
      return null
    }

    var diskWriteMs = 0L
    if (useDiskCache && options.diskCachePolicy.writeEnabled) {
      if (enqueueDiskWrite != null) {
        enqueueDiskWrite.invoke(cache, diskKey, request.file.name, bitmap)
      } else {
        diskWriteMs = withContext(diskIoContext) {
          val writeStart = TimeSource.Monotonic.markNow()
          writeBitmapToDiskCache(cache, diskKey, request.file.name, bitmap)
          writeStart.elapsedNow().inWholeMilliseconds
        }
      }
    }

    if (renderMs >= SLOW_RENDER_LOG_THRESHOLD_MS) {
      logcat(LogPriority.DEBUG) {
        "Slow thumbnail render: kind=${request.kind.name}, targetPx=$targetPx, " +
          "renderMs=$renderMs, diskWriteMs=$diskWriteMs, sizeBytes=${request.sizeBytes}"
      }
    }

    return ImageFetchResult(
      image = bitmap.asImage(),
      isSampled = true,
      dataSource = DataSource.DISK,
    )
  }

  private fun openDiskCacheSnapshot(cache: DiskCache, key: String): DiskCache.Snapshot? = try {
    cache.openSnapshot(key)
  } catch (e: IOException) {
    logcat(LogPriority.DEBUG) { "Thumbnail disk cache read failed for ${request.file.name}: ${e.asLog()}" }
    null
  }

  private data class PendingDiskWrite(
    val cache: DiskCache,
    val diskKey: String,
    val fileName: String,
    val bitmap: Bitmap,
  )

  class Factory(private val ioDispatcher: CoroutineDispatcher, private val diskWriteScope: CoroutineScope? = null) :
    Fetcher.Factory<FilePreviewRequest> {
    private val generalRenderContext: CoroutineContext =
      ioDispatcher.limitedParallelism(MAX_CONCURRENT_GENERAL_RENDERS)
    private val pdfRenderContext: CoroutineContext =
      ioDispatcher.limitedParallelism(MAX_CONCURRENT_PDF_RENDERS)
    private val videoRenderContext: CoroutineContext =
      ioDispatcher.limitedParallelism(MAX_CONCURRENT_VIDEO_RENDERS)
    private val diskWriteContext: CoroutineContext =
      ioDispatcher.limitedParallelism(MAX_CONCURRENT_DISK_WRITES)
    private val failedKeysCache = LruCache<String, Boolean>(NEGATIVE_CACHE_MAX_ENTRIES)
    private val diskWriteQueue: Channel<PendingDiskWrite> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      val scope = requireNotNull(diskWriteScope)
      Channel<PendingDiskWrite>(
        capacity = DISK_WRITE_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
      ).also { channel ->
        repeat(MAX_CONCURRENT_DISK_WRITES) {
          scope.launch(diskWriteContext) {
            for (item in channel) {
              writeBitmapToDiskCache(item.cache, item.diskKey, item.fileName, item.bitmap)
            }
          }
        }
      }
    }
    private val enqueueDiskWrite: ((DiskCache, String, String, Bitmap) -> Unit)? =
      if (diskWriteScope != null) {
        { cache, diskKey, fileName, bitmap ->
          diskWriteQueue.trySend(PendingDiskWrite(cache, diskKey, fileName, bitmap))
        }
      } else {
        null
      }

    override fun create(
      data: FilePreviewRequest,
      options: Options,
      imageLoader: ImageLoader,
    ): Fetcher? = if (data.kind.supportsThumbnailPreview) {
      val renderCtx = when (data.kind) {
        FileVisualKind.PDF -> pdfRenderContext
        FileVisualKind.VIDEO -> videoRenderContext
        else -> generalRenderContext
      }
      FileThumbnailFetcher(
        request = data,
        options = options,
        renderContext = renderCtx,
        diskIoContext = ioDispatcher,
        diskCache = imageLoader.diskCache,
        enqueueDiskWrite = enqueueDiskWrite,
        failedKeysCache = failedKeysCache,
      )
    } else {
      null
    }
  }

  internal companion object {
    internal const val COMPACT_THUMBNAIL_PX = 160
    internal const val DEFAULT_THUMBNAIL_PX = 256
    internal const val MAX_THUMBNAIL_PX = 512
    internal const val MAX_CONCURRENT_DISK_WRITES = 2
    internal const val DISK_WRITE_QUEUE_CAPACITY = 16
    private const val LOG_TAG = "FileThumbnailFetcher"
    private const val MAX_CONCURRENT_GENERAL_RENDERS = 4
    private const val MAX_CONCURRENT_PDF_RENDERS = 1
    private const val MAX_CONCURRENT_VIDEO_RENDERS = 2
    private const val NEGATIVE_CACHE_MAX_ENTRIES = 256
    private const val SLOW_RENDER_LOG_THRESHOLD_MS = 50L
    private const val THUMBNAIL_WEBP_QUALITY = 80
    private const val MIME_WEBP = "image/webp"

    internal fun writeBitmapToDiskCache(
      cache: DiskCache,
      key: String,
      fileName: String,
      bitmap: Bitmap,
    ) {
      if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return
      val editor = try {
        cache.openEditor(key)
      } catch (e: IOException) {
        logcat(LOG_TAG, LogPriority.DEBUG) { "Thumbnail disk cache editor failed for $fileName: ${e.asLog()}" }
        null
      } ?: return

      var committed = false
      try {
        var compressed = false
        cache.fileSystem.write(editor.data) {
          compressed = bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, THUMBNAIL_WEBP_QUALITY, outputStream())
        }
        if (compressed) {
          editor.commit()
          committed = true
        }
      } catch (e: IOException) {
        logcat(LOG_TAG, LogPriority.DEBUG) { "Thumbnail disk cache write failed for $fileName: ${e.asLog()}" }
      } finally {
        if (!committed) {
          try {
            editor.abort()
          } catch (e: IOException) {
            logcat(LOG_TAG, LogPriority.DEBUG) { "Thumbnail disk cache abort failed for $fileName: ${e.asLog()}" }
          }
        }
      }
    }

    internal fun snapTargetSizePx(requestedPx: Int): Int = when {
      requestedPx <= COMPACT_THUMBNAIL_PX -> COMPACT_THUMBNAIL_PX
      requestedPx <= DEFAULT_THUMBNAIL_PX -> DEFAULT_THUMBNAIL_PX
      else -> MAX_THUMBNAIL_PX
    }

    internal fun resolveTargetSizePx(options: Options): Int {
      val width = (options.size.width as? Dimension.Pixels)?.px ?: DEFAULT_THUMBNAIL_PX
      val height = (options.size.height as? Dimension.Pixels)?.px ?: DEFAULT_THUMBNAIL_PX
      return snapTargetSizePx(maxOf(width, height))
    }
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

  @Suppress("TooGenericExceptionCaught")
  fun renderImageThumbnail(file: File, targetMaxPx: Int): Bitmap? {
    if (!file.isFile) return null
    return try {
      val source = ImageDecoder.createSource(file)
      ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_DEFAULT
        val srcW = info.size.width
        val srcH = info.size.height
        val longest = maxOf(srcW, srcH)
        if (longest > targetMaxPx && srcW > 0 && srcH > 0) {
          val scale = targetMaxPx.toFloat() / longest.toFloat()
          val outW = (srcW * scale).roundToInt().coerceAtLeast(1)
          val outH = (srcH * scale).roundToInt().coerceAtLeast(1)
          decoder.setTargetSize(outW, outH)
        }
      }
    } catch (e: IOException) {
      logcat(LogPriority.DEBUG) { "Image thumbnail read failed for ${file.name}: ${e.asLog()}" }
      null
    } catch (e: RuntimeException) {
      logcat(LogPriority.DEBUG) { "Image thumbnail decode failed for ${file.name}: ${e.asLog()}" }
      null
    }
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
