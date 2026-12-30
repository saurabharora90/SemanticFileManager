package dev.bongballe.data.index

import java.util.Locale

/**
 * Shared Unicode-safe tokenization, opaque-filename detection, and generic-label rules used by both
 * automatic dossier clustering (`:data:index:impl`) and LLM dossier labeling (`:data:llm:impl`).
 */
object DossierNamingRules {
  private val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]{3,}")
  private val WORD_SPLIT_REGEX = Regex("[^\\p{L}\\p{Nd}]+")
  private val CAMEL_BOUNDARY_REGEX = Regex("(?<=\\p{Ll})(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})")
  private val AUTO_ID_TOKEN_REGEX =
    Regex("^(?:wa|img|vid|pxl|dsc|stk|mvimg|dcim|fb|ig|snap|ptt|aud|ss|pic|doc|scan|cam)\\d+$|^[0-9a-f]{8,}$")

  private val CONNECTOR_WORDS = setOf(
    "and", "or", "of", "the", "my", "for", "with", "to", "in", "on", "all", "by", "from",
  )

  private val STOPWORDS = setOf(
    "pdf", "jpg", "jpeg", "png", "docx", "txt", "doc", "csv", "md", "scan", "scans", "img", "file", "files",
    "pxl", "vid", "dsc", "stk", "mvimg", "screenshot", "screenshots", "whatsapp", "snapchat", "telegram",
    "instagram", "messenger", "signal", "audio", "voice", "ptt", "recording", "camera", "photo", "photos",
    "image", "images", "picture", "pictures", "pic", "pics", "video", "videos", "media", "sticker", "stickers",
    "gif", "gifs", "meme", "memes", "mp4", "mp3", "apk", "zip", "download", "downloads", "untitled",
    "sent", "private", "received", "shared", "share", "save", "saved", "edit", "edited", "cropped",
    "thumb", "thumbnail", "thumbnails", "backup", "backups", "collection", "collections", "gallery",
    "album", "albums", "record", "records", "random", "various", "assorted", "stuff", "misc", "miscellaneous",
    "other", "others", "archive", "archives", "personal", "general", "project", "projects", "folder", "folders",
    "item", "items", "note", "notes", "docs", "pages", "text", "info", "data", "com", "www", "http", "https",
    "org", "net", "android", "storage", "emulated", "dcim", "attachment", "attachments", "upload", "uploads",
    "copy", "final", "draft", "new", "the", "and", "for", "with", "from", "that", "this",
    "your", "are", "was", "were", "has", "have", "had", "not", "but", "all", "can", "will",
    "document", "documents", "page", "date", "total", "amount", "number", "name", "per", "none", "unknown",
  )

  private val GENERIC_LABEL_WORDS = setOf(
    "photo", "photos", "image", "images", "picture", "pictures", "pic", "pics", "media",
    "note", "notes", "doc", "docs", "document", "documents", "file", "files", "folder", "folders",
    "archive", "archives", "personal", "general", "project", "projects", "misc", "miscellaneous",
    "other", "others", "various", "assorted", "random", "stuff", "item", "items", "collection", "collections",
    "gallery", "album", "albums", "screenshot", "screenshots", "scan", "scans", "download", "downloads",
    "upload", "uploads", "attachment", "attachments", "record", "records", "data", "info", "text",
    "backup", "backups", "whatsapp", "snapchat", "telegram", "instagram", "messenger", "camera",
    "sent", "private", "received", "sticker", "stickers", "gif", "gifs", "meme", "memes",
    "video", "videos", "audio", "voice", "untitled", "none", "unknown", "copy", "final", "draft", "new",
    "img", "stk", "pxl", "vid", "dsc",
  )

  private val CANONICAL_DROP_WORDS = setOf("and", "the", "of", "my", "for")

  fun splitCamelCase(text: String): String =
    CAMEL_BOUNDARY_REGEX.replace(text, " ")

  fun tokenizeMeaningful(text: String): List<String> =
    TOKEN_REGEX.findAll(splitCamelCase(text).lowercase(Locale.ROOT))
      .map { it.value }
      .filter { token ->
        !token.all(Char::isDigit) &&
          token.count(Char::isLetter) >= 2 &&
          !AUTO_ID_TOKEN_REGEX.matches(token) &&
          token !in STOPWORDS
      }
      .toList()

  fun meaningfulFilenameTokens(displayName: String): List<String> =
    tokenizeMeaningful(displayName.substringBeforeLast('.'))

  fun isOpaqueFilename(displayName: String): Boolean =
    meaningfulFilenameTokens(displayName).isEmpty()

  fun meaningfulEmbeddingTitle(displayName: String): String? =
    displayName.takeIf { !isOpaqueFilename(it) }

  fun isGenericDossierLabel(label: String): Boolean {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return true
    if (trimmed.equals("none", ignoreCase = true) ||
      trimmed.equals("n/a", ignoreCase = true) ||
      trimmed.equals("null", ignoreCase = true)
    ) {
      return true
    }
    val tokens = splitCamelCase(trimmed)
      .lowercase(Locale.ROOT)
      .split(WORD_SPLIT_REGEX)
      .filter { it.isNotBlank() && it !in CONNECTOR_WORDS }
    if (tokens.isEmpty()) return true
    return tokens.all { token ->
      token.all(Char::isDigit) ||
        AUTO_ID_TOKEN_REGEX.matches(token) ||
        token in GENERIC_LABEL_WORDS
    }
  }

  fun canonicalDossierLabelKey(label: String): String =
    splitCamelCase(label)
      .lowercase(Locale.ROOT)
      .split(WORD_SPLIT_REGEX)
      .filter { it.isNotBlank() && it !in CANONICAL_DROP_WORDS }
      .map { token ->
        if (token.length > 3 &&
          token.endsWith('s') &&
          !token.endsWith("ss") &&
          !token.endsWith("us") &&
          !token.endsWith("is")
        ) {
          token.dropLast(1)
        } else {
          token
        }
      }
      .joinToString(" ")
}
