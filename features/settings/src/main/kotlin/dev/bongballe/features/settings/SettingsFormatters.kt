package dev.bongballe.features.settings

import dev.bongballe.data.embedding.EmbedderResolution
import dev.bongballe.libs.model.LlmAvailability
import java.text.NumberFormat
import java.util.Locale

internal fun formatSettingsByteSize(bytes: Long): String {
  val safe = bytes.coerceAtLeast(0L)
  val kb = 1_024.0
  val mb = kb * 1_024.0
  val gb = mb * 1_024.0
  return when {
    safe >= gb -> String.format(Locale.US, "%.1f GB", safe / gb)
    safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
    safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
    else -> "$safe B"
  }
}

internal fun formatIntegerCount(value: Number): String {
  val safe = value.toLong().coerceAtLeast(0L)
  return NumberFormat.getIntegerInstance(Locale.US).format(safe)
}

internal fun formatFileCount(count: Int): String {
  val safe = count.coerceAtLeast(0)
  val formatted = formatIntegerCount(safe)
  return if (safe == 1) "$formatted file" else "$formatted files"
}

internal fun formatExcludedFolderCount(count: Int): String {
  val safe = count.coerceAtLeast(0)
  return when (safe) {
    0 -> "None"
    1 -> "1 folder"
    else -> "$safe folders"
  }
}

internal fun formatEmbedderStatusForModelSheet(
  resolution: EmbedderResolution?,
  indexedSignature: String?,
): String = when {
  indexedSignature != null -> "Active ($indexedSignature)"
  resolution is EmbedderResolution.Ready -> "Ready (${resolution.descriptor.modelSignature})"
  resolution is EmbedderResolution.TransientError -> "Pending model download (BM25 active)"
  resolution is EmbedderResolution.Unavailable -> "Keyword-only (BM25)"
  else -> "Checking..."
}

internal fun formatEmbedderStatusForInspector(
  resolution: EmbedderResolution?,
  indexedSignature: String?,
): String = when {
  indexedSignature != null -> indexedSignature
  resolution is EmbedderResolution.Ready -> "Ready (pending next scan)"
  resolution is EmbedderResolution.TransientError -> "Pending download (BM25)"
  resolution is EmbedderResolution.Unavailable -> "Keyword-only (BM25)"
  else -> "Checking..."
}

internal fun formatLocalModelSummary(availability: LlmAvailability): LocalModelSummary = when (availability) {
  is LlmAvailability.Ready -> LocalModelSummary(
    headline = "${availability.modelName} · Ready on ${availability.backend}",
    detail = "Runs locally on ${availability.backend} for Ask answers and overnight dossier label refinement. " +
      "Document content stays on this device.",
    tone = LocalModelStatusTone.Ready,
    availability = availability,
  )
  is LlmAvailability.ModelNotInstalled -> LocalModelSummary(
    headline = "Model not installed",
    detail = "Local LLM weights were not found at ${availability.expectedPath}. " +
      "Keyword search, indexing, and rule-based dossiers still run on-device.",
    tone = LocalModelStatusTone.Unavailable,
    availability = availability,
  )
  is LlmAvailability.DeviceUnsupported -> LocalModelSummary(
    headline = "Not supported on this device",
    detail = availability.reason,
    tone = LocalModelStatusTone.Unavailable,
    availability = availability,
  )
  is LlmAvailability.Error -> LocalModelSummary(
    headline = "Status unavailable",
    detail = availability.reason,
    tone = LocalModelStatusTone.Error,
    availability = availability,
  )
}
