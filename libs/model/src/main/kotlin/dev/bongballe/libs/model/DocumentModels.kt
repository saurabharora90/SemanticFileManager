package dev.bongballe.libs.model

import kotlinx.serialization.Serializable

/**
 * Stable identifier for an indexed document, represented as its path relative to shared external
 * storage (for example, `Documents/lease-2026.pdf`).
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
enum class ScanRoot(val relativeDir: String) {
  DOCUMENTS("Documents"),
  DOWNLOAD("Download"),
  WHATSAPP_DOCUMENTS("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents"),
  TELEGRAM_DOCUMENTS("Android/media/org.telegram.messenger/Telegram/Telegram Documents"),
}

@Serializable
enum class DocumentType {
  PDF,
  DOCX,
  TEXT,
  MARKDOWN,
  OTHER,
}

@Serializable
data class DocumentMetadata(
  val id: DocumentId,
  val displayName: String,
  val type: DocumentType,
  val scanRoot: ScanRoot,
  val sizeBytes: Long,
  val lastModifiedEpochMillis: Long,
  val sha256: String? = null,
  val pageCount: Int = 0,
  val mediaStoreGeneration: Long = 0L,
  val trashedAtEpochMillis: Long? = null,
) {
  init {
    require(displayName.isNotBlank()) { "displayName must not be blank." }
    require(sizeBytes >= 0L) { "sizeBytes must be non-negative (got $sizeBytes)." }
    require(pageCount >= 0) { "pageCount must be non-negative (got $pageCount)." }
  }

  val isTrashed: Boolean
    get() = trashedAtEpochMillis != null
}

@Serializable
data class TrashedDocument(
  val id: DocumentId,
  val displayName: String,
  val originalPath: String,
  val trashedAtEpochMillis: Long,
  val sizeBytes: Long,
) {
  init {
    require(displayName.isNotBlank()) { "displayName must not be blank." }
    require(originalPath.isNotBlank()) { "originalPath must not be blank." }
    require(sizeBytes >= 0L) { "sizeBytes must be non-negative (got $sizeBytes)." }
  }
}
