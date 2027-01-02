package dev.bongballe.features.settings

import dev.bongballe.data.embedding.EmbedderStatus
import dev.bongballe.libs.base.AppConfig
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

private val integerFormat = ThreadLocal.withInitial { NumberFormat.getIntegerInstance(Locale.US) }

internal fun formatIntegerCount(value: Number): String {
  val safe = value.toLong().coerceAtLeast(0L)
  return requireNotNull(integerFormat.get()).format(safe)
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
  status: EmbedderStatus?,
  indexedSignature: String?,
): String = when {
  indexedSignature != null -> "Active ($indexedSignature)"
  status is EmbedderStatus.Ready -> "Ready (${status.descriptor.modelSignature})"
  status is EmbedderStatus.DownloadPending -> "Pending model download (BM25 active)"
  status is EmbedderStatus.Downloading -> "Downloading model (BM25 active)"
  status is EmbedderStatus.QuotaExceeded -> "Temporarily paused (quota limit; BM25 active)"
  status is EmbedderStatus.TransientError -> "Temporarily unavailable (BM25 active)"
  status is EmbedderStatus.Unavailable -> "Keyword-only (BM25)"
  else -> "Checking..."
}

internal fun formatEmbedderStatusForInspector(
  status: EmbedderStatus?,
  indexedSignature: String?,
): String = when {
  indexedSignature != null -> indexedSignature
  status is EmbedderStatus.Ready -> "Ready (pending next scan)"
  status is EmbedderStatus.DownloadPending -> "Pending download (BM25)"
  status is EmbedderStatus.Downloading -> "Downloading (BM25)"
  status is EmbedderStatus.QuotaExceeded -> "Paused: quota (BM25)"
  status is EmbedderStatus.TransientError -> "Temporarily unavailable (BM25)"
  status is EmbedderStatus.Unavailable -> "Keyword-only (BM25)"
  else -> "Checking..."
}

internal fun formatLocalModelSummary(availability: LlmAvailability): LocalModelSummary = when (availability) {
  is LlmAvailability.Ready -> LocalModelSummary(
    headline = "${availability.modelName} · Ready",
    detail = "Uses the system-managed Gemini Nano model via Android AICore for Ask answers and smart collection " +
      "names. No extra model weights are stored by this app, and documents stay on-device.",
    tone = LocalModelStatusTone.Ready,
    availability = availability,
  )
  LlmAvailability.Downloadable -> LocalModelSummary(
    headline = "Gemini Nano ready to set up",
    detail = "This device supports the shared Gemini Nano model through Android AICore. Activate it to enable " +
      "Ask answers and smart collection names with zero per-app model weights.",
    tone = LocalModelStatusTone.Unavailable,
    availability = availability,
  )
  LlmAvailability.Downloading -> LocalModelSummary(
    headline = "Preparing Gemini Nano...",
    detail = "Android AICore is preparing the shared Gemini Nano model on this device. Keyword search, OCR, " +
      "and collections keep working in the meantime.",
    tone = LocalModelStatusTone.Checking,
    availability = availability,
  )
  is LlmAvailability.Unavailable -> LocalModelSummary(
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

internal fun formatDebugVersionLabel(appConfig: AppConfig): String? {
  if (!appConfig.isDebugToolsEnabled) return null
  return "Version ${appConfig.versionName} (${appConfig.versionCode}) · ${appConfig.buildType}"
}
