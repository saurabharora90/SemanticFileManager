package dev.bongballe.features.files

import android.webkit.MimeTypeMap
import androidx.annotation.DrawableRes
import dev.bongballe.libs.model.DocumentType
import java.util.Locale

/**
 * Dynamic file type grouping derived from file extensions, system MIME types, and [DocumentType].
 */
enum class FileTypeCategory(val label: String, @param:DrawableRes val iconRes: Int) {
  IMAGES("Images", R.drawable.ic_files_image),
  VIDEOS("Videos", R.drawable.ic_files_video),
  AUDIO("Audio", R.drawable.ic_files_audio),
  PDFS("PDFs", R.drawable.ic_files_pdf),
  DOCUMENTS("Documents", R.drawable.ic_files_doc),
  SPREADSHEETS("Spreadsheets", R.drawable.ic_files_doc),
  PRESENTATIONS("Presentations", R.drawable.ic_files_doc),
  WEB_PAGES("Web pages", R.drawable.ic_files_html),
  TEXT_NOTES("Text & notes", R.drawable.ic_files_text),
  ARCHIVES("Archives", R.drawable.ic_files_archive),
  APPS("Apps", R.drawable.ic_files_archive),
  OTHER("Other files", R.drawable.ic_files_doc),
  ;

  companion object {
    private val APP_EXTENSIONS = setOf("apk", "apks", "xapk", "aab")
    private val SPREADSHEET_EXTENSIONS = setOf("xls", "xlsx", "ods", "numbers", "csv", "tsv")
    private val PRESENTATION_EXTENSIONS = setOf("ppt", "pptx", "odp", "key")
    private val DOCUMENT_EXTENSIONS = setOf("doc", "docx", "odt", "rtf", "pages")
    private val WEB_PAGE_EXTENSIONS = setOf("html", "htm", "xhtml", "mhtml", "mht")
    private val TEXT_EXTENSIONS = setOf(
      "txt",
      "md",
      "markdown",
      "log",
      "json",
      "xml",
      "yaml",
      "yml",
      "ini",
      "conf",
      "properties",
    )
    private val IMAGE_EXTENSIONS = setOf(
      "png",
      "jpg",
      "jpeg",
      "webp",
      "heic",
      "heif",
      "bmp",
      "gif",
      "svg",
      "ico",
      "dng",
      "raw",
      "avif",
    )
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "wmv", "flv", "ts")
    private val AUDIO_EXTENSIONS = setOf(
      "mp3",
      "wav",
      "flac",
      "aac",
      "m4a",
      "ogg",
      "opus",
      "wma",
      "amr",
      "mid",
      "midi",
      "aiff",
    )
    private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz")

    fun resolve(
      fileName: String,
      documentType: DocumentType = DocumentType.OTHER,
      mimeTypeResolver: (String) -> String? = ::defaultMimeTypeForExtension,
    ): FileTypeCategory {
      val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
      val byExtension = resolveByExtension(ext)
      if (byExtension != null) return byExtension
      if (ext.isNotEmpty()) {
        val byMime = mimeTypeResolver(ext)?.lowercase(Locale.ROOT)?.let(::resolveByMimeType)
        if (byMime != null) return byMime
      }
      return when (documentType) {
        DocumentType.PDF -> PDFS
        DocumentType.IMAGE -> IMAGES
        DocumentType.DOCX -> DOCUMENTS
        DocumentType.TEXT, DocumentType.MARKDOWN -> TEXT_NOTES
        DocumentType.OTHER -> OTHER
      }
    }

    private fun resolveByExtension(ext: String): FileTypeCategory? = when (ext) {
      "pdf" -> PDFS
      in APP_EXTENSIONS -> APPS
      in SPREADSHEET_EXTENSIONS -> SPREADSHEETS
      in PRESENTATION_EXTENSIONS -> PRESENTATIONS
      in DOCUMENT_EXTENSIONS -> DOCUMENTS
      in WEB_PAGE_EXTENSIONS -> WEB_PAGES
      in TEXT_EXTENSIONS -> TEXT_NOTES
      in IMAGE_EXTENSIONS -> IMAGES
      in VIDEO_EXTENSIONS -> VIDEOS
      in AUDIO_EXTENSIONS -> AUDIO
      in ARCHIVE_EXTENSIONS -> ARCHIVES
      else -> null
    }

    private fun resolveByMimeType(mime: String): FileTypeCategory? = when {
      mime == "application/pdf" -> PDFS
      mime == "application/vnd.android.package-archive" -> APPS
      mime.startsWith("image/") -> IMAGES
      mime.startsWith("video/") -> VIDEOS
      mime.startsWith("audio/") -> AUDIO
      mime == "text/html" || mime == "application/xhtml+xml" -> WEB_PAGES
      mime.contains("spreadsheet") || mime.contains("excel") || mime == "text/csv" -> SPREADSHEETS
      mime.contains("presentation") || mime.contains("powerpoint") -> PRESENTATIONS
      mime.contains("wordprocessing") ||
        mime == "application/msword" ||
        mime == "application/rtf" ||
        mime.contains("opendocument.text") -> DOCUMENTS
      mime.startsWith("text/") -> TEXT_NOTES
      mime.contains("zip") ||
        mime.contains("tar") ||
        mime.contains("gzip") ||
        mime.contains("compressed") ||
        mime.contains("archive") -> ARCHIVES
      else -> null
    }

    private fun defaultMimeTypeForExtension(ext: String): String? =
      MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
  }
}
