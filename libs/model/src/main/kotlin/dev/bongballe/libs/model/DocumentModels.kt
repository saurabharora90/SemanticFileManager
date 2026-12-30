package dev.bongballe.libs.model

import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * Stable identifier for an indexed file or folder, represented as its path relative to primary
 * shared external storage (for example, `Documents/lease-2026.pdf`).
 */
@Serializable
@JvmInline
value class DocumentId(val relativePath: String) {
  init {
    require(relativePath.isNotBlank()) { "DocumentId relativePath must not be blank." }
    require(!relativePath.startsWith("/")) {
      "DocumentId relativePath must be relative (got '$relativePath')."
    }
  }
}

@Serializable
enum class ExtractionStatus {
  PENDING,
  INDEXED,
  METADATA_ONLY,
  FAILED,
}

@Serializable
enum class DocumentType {
  PDF,
  DOCX,
  TEXT,
  MARKDOWN,
  IMAGE,
  OTHER,
}

@Serializable
data class DocumentMetadata(
  val id: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val sizeBytes: Long,
  val lastModifiedEpochMillis: Long,
  val extractionStatus: ExtractionStatus = ExtractionStatus.INDEXED,
  val sha256: String? = null,
  val dHash: Long? = null,
  val imageWidthPx: Int? = null,
  val imageHeightPx: Int? = null,
  val pageCount: Int = 0,
  val trashedAtEpochMillis: Long? = null,
  val hasUnocredPages: Boolean = false,
) {
  init {
    require(displayName.isNotBlank()) { "displayName must not be blank." }
    require(sizeBytes >= 0L) { "sizeBytes must be non-negative (got $sizeBytes)." }
    require(pageCount >= 0) { "pageCount must be non-negative (got $pageCount)." }
    require((imageWidthPx == null) == (imageHeightPx == null)) {
      "imageWidthPx and imageHeightPx must both be set or both be null."
    }
    require(imageWidthPx == null || imageWidthPx >= 1) {
      "imageWidthPx must be positive (got $imageWidthPx)."
    }
    require(imageHeightPx == null || imageHeightPx >= 1) {
      "imageHeightPx must be positive (got $imageHeightPx)."
    }
  }

  val isTrashed: Boolean
    get() = trashedAtEpochMillis != null

  val parentFolder: String
    get() = id.relativePath.substringBeforeLast('/', missingDelimiterValue = "")

  val sourceLabel: String
    get() {
      val path = id.relativePath
      val lower = path.lowercase(Locale.ROOT)
      if (lower.startsWith("android/media/")) {
        val pkg = path.drop("android/media/".length).substringBefore('/')
        val lowerPkg = pkg.lowercase(Locale.ROOT)
        return when {
          "whatsapp" in lowerPkg -> "WhatsApp"
          "telegram" in lowerPkg -> "Telegram"
          pkg.isNotBlank() -> pkg.substringAfterLast('.').replaceFirstChar { it.titlecase(Locale.ROOT) }
          else -> "Media"
        }
      }
      if ("/screenshots/" in lower) return "Screenshots"
      val topLevel = path.substringBefore('/', missingDelimiterValue = "")
      return topLevel.ifBlank { "Storage" }
    }

  val pixelCount: Long?
    get() = if (imageWidthPx != null && imageHeightPx != null) {
      imageWidthPx.toLong() * imageHeightPx.toLong()
    } else {
      null
    }
}

@Serializable
data class TrashedDocument(
  val id: DocumentId,
  val displayName: String,
  val originalPath: String,
  val trashedAtEpochMillis: Long,
  val sizeBytes: Long,
  val isDirectory: Boolean = false,
) {
  init {
    require(displayName.isNotBlank()) { "displayName must not be blank." }
    require(originalPath.isNotBlank()) { "originalPath must not be blank." }
    require(sizeBytes >= 0L) { "sizeBytes must be non-negative (got $sizeBytes)." }
  }
}
