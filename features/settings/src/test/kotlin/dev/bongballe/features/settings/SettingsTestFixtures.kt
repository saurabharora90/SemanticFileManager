package dev.bongballe.features.settings

import dev.bongballe.data.embedding.EmbedderDescriptor
import dev.bongballe.data.embedding.EmbedderStatus
import dev.bongballe.libs.model.IndexProgress
import dev.bongballe.libs.model.IndexStats
import dev.bongballe.libs.model.LlmAvailability
import dev.bongballe.libs.model.UserPreferences

internal object SettingsTestFixtures {
  val sampleStats = IndexStats(
    totalDocumentCount = 1_482,
    indexedDocumentCount = 1_310,
    metadataOnlyCount = 94,
    pendingCameraCount = 62,
    pendingOcrModelCount = 12,
    failedDocumentCount = 4,
    totalChunkCount = 8_940L,
    dossierCount = 14,
    activeInsightCount = 5,
    indexSizeBytes = 38L * 1_024L * 1_024L,
    embedderSignature = "embedding-gemma-256d",
  )

  val readyUiState = SettingsUiState(
    preferences = UserPreferences(
      excludedRelativeDirs = setOf("DCIM/Work", "Download/Archive"),
      ocrEnabled = true,
      smartDossierLabelsEnabled = true,
      deadlineRemindersEnabled = true,
      duplicateAlertsEnabled = true,
      weeklyStorageDigestEnabled = false,
    ),
    indexProgress = IndexProgress.Completed(indexedCount = 1_310, skippedCount = 94, removedCount = 0),
    indexStats = sampleStats,
    statsLoaded = true,
    localModel = formatLocalModelSummary(LlmAvailability.Ready(modelName = "Gemini Nano")),
    embedderStatus = EmbedderStatus.Ready(EmbedderDescriptor("embedding-gemma-256d", 256)),
    debugVersionLabel = "Version 0.1.0 (1) · debug",
  )

  val unavailableUiState = SettingsUiState(
    preferences = UserPreferences(
      excludedRelativeDirs = emptySet(),
      ocrEnabled = false,
      smartDossierLabelsEnabled = false,
      deadlineRemindersEnabled = true,
      duplicateAlertsEnabled = false,
      weeklyStorageDigestEnabled = true,
    ),
    indexProgress = IndexProgress.Idle,
    indexStats = IndexStats(
      totalDocumentCount = 124,
      indexedDocumentCount = 90,
      metadataOnlyCount = 34,
      totalChunkCount = 512L,
      indexSizeBytes = 4L * 1_024L * 1_024L,
    ),
    statsLoaded = true,
    localModel = formatLocalModelSummary(
      LlmAvailability.Unavailable(
        "Gemini Nano via Android AICore is not supported on this device. " +
          "Keyword search, OCR, and collections still run on-device.",
      ),
    ),
    embedderStatus = EmbedderStatus.Unavailable,
  )
}
