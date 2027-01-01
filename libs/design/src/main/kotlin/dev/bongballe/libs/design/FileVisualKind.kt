package dev.bongballe.libs.design

import androidx.annotation.DrawableRes
import dev.bongballe.libs.model.DocumentType
import java.util.Locale

/**
 * Richer visual file category used for thumbnail previews, specialized icons, and details labels.
 */
enum class FileVisualKind(val supportsThumbnailPreview: Boolean, val isDocumentPaperPreview: Boolean) {
  PDF(supportsThumbnailPreview = true, isDocumentPaperPreview = true),
  IMAGE(supportsThumbnailPreview = true, isDocumentPaperPreview = false),
  DOCX(supportsThumbnailPreview = true, isDocumentPaperPreview = true),
  DOCUMENT(supportsThumbnailPreview = false, isDocumentPaperPreview = false),
  HTML(supportsThumbnailPreview = true, isDocumentPaperPreview = true),
  TEXT(supportsThumbnailPreview = true, isDocumentPaperPreview = true),
  AUDIO(supportsThumbnailPreview = false, isDocumentPaperPreview = false),
  VIDEO(supportsThumbnailPreview = true, isDocumentPaperPreview = false),
  ARCHIVE(supportsThumbnailPreview = false, isDocumentPaperPreview = false),
  OTHER(supportsThumbnailPreview = false, isDocumentPaperPreview = false),
  ;

  val iconRes: Int
    @DrawableRes get() = when (this) {
      PDF -> R.drawable.ic_design_pdf
      IMAGE -> R.drawable.ic_design_image
      DOCX, DOCUMENT -> R.drawable.ic_design_doc
      HTML -> R.drawable.ic_design_html
      TEXT -> R.drawable.ic_design_text
      AUDIO -> R.drawable.ic_design_audio
      VIDEO -> R.drawable.ic_design_video
      ARCHIVE -> R.drawable.ic_design_archive
      OTHER -> R.drawable.ic_design_doc
    }

  val detailsLabel: String
    get() = when (this) {
      PDF -> "PDF"
      IMAGE -> "Image"
      DOCX -> "DOCX"
      DOCUMENT -> "Document"
      HTML -> "HTML"
      TEXT -> "TXT"
      AUDIO -> "Audio"
      VIDEO -> "Video"
      ARCHIVE -> "Archive"
      OTHER -> "File"
    }

  companion object {
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "bmp", "gif")
    private val DOCX_EXTENSIONS = setOf("docx")
    private val LEGACY_DOC_EXTENSIONS = setOf("doc", "odt", "rtf")
    private val HTML_EXTENSIONS = setOf("html", "htm", "xhtml", "mhtml")
    private val TEXT_EXTENSIONS = setOf(
      "txt", "md", "markdown", "log", "csv", "json", "xml", "yaml", "yml", "ini", "properties", "conf",
    )
    private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "flac", "aac", "m4a", "ogg", "opus", "wma", "amr", "mid", "midi")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "wmv", "flv")
    private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")

    fun resolve(
      fileName: String,
      documentType: DocumentType = DocumentType.OTHER,
    ): FileVisualKind {
      val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
      return when (ext) {
        "pdf" -> PDF
        in IMAGE_EXTENSIONS -> IMAGE
        in DOCX_EXTENSIONS -> DOCX
        in LEGACY_DOC_EXTENSIONS -> DOCUMENT
        in HTML_EXTENSIONS -> HTML
        in TEXT_EXTENSIONS -> TEXT
        in AUDIO_EXTENSIONS -> AUDIO
        in VIDEO_EXTENSIONS -> VIDEO
        in ARCHIVE_EXTENSIONS -> ARCHIVE
        else -> when (documentType) {
          DocumentType.PDF -> PDF
          DocumentType.IMAGE -> IMAGE
          DocumentType.DOCX -> DOCUMENT
          DocumentType.TEXT, DocumentType.MARKDOWN -> TEXT
          DocumentType.OTHER -> OTHER
        }
      }
    }

    /** Returns true when the file is a raster image format decoded inline by Coil. */
    fun isInlineImage(
      fileName: String,
      documentType: DocumentType = DocumentType.OTHER,
    ): Boolean = resolve(fileName, documentType) == IMAGE
  }
}
