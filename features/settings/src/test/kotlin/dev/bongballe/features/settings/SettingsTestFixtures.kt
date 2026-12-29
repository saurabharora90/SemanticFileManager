package dev.bongballe.features.settings

import dev.bongballe.data.embedding.EmbedderDescriptor
import dev.bongballe.data.embedding.EmbedderResolution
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
      overnightEnrichmentEnabled = true,
      deadlineRemindersEnabled = true,
      duplicateAlertsEnabled = true,
      weeklyStorageDigestEnabled = false,
    ),
    indexProgress = IndexProgress.Completed(indexedCount = 1_310, skippedCount = 94, removedCount = 0),
    indexStats = sampleStats,
    statsLoaded = true,
    localModel = formatLocalModelSummary(LlmAvailability.Ready(modelName = "Gemma 4 E2B", backend = "GPU")),
    embedderResolution = EmbedderResolution.Ready(EmbedderDescriptor("embedding-gemma-256d", 256)),
  )

  val unavailableUiState = SettingsUiState(
    preferences = UserPreferences(
      excludedRelativeDirs = emptySet(),
      ocrEnabled = false,
      overnightEnrichmentEnabled = false,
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
      LlmAvailability.ModelNotInstalled("/data/local/models/gemma-4-e2b.litertlm"),
    ),
    embedderResolution = EmbedderResolution.Unavailable,
  )
}
