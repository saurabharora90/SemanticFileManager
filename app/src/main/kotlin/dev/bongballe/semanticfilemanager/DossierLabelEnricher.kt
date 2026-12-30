package dev.bongballe.semanticfilemanager

import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.data.llm.LlmBackgroundBlockedException
import dev.bongballe.data.llm.LlmQuotaExceededException
import dev.bongballe.data.llm.LlmTransientException
import dev.bongballe.data.preferences.UserPreferencesRepository
import dev.bongballe.libs.base.AppLifecycleMonitor
import dev.bongballe.libs.base.AppLifecycleState
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.LlmAvailability
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.first
import logcat.LogPriority
import logcat.logcat

/**
 * Foreground-only enrichment pass that refines unlabeled automatic dossier names via shared Gemini
 * Nano (Android AICore) without ever overwriting user-renamed or already-enriched dossiers.
 *
 * Enforces foreground lifecycle checks, single-flight execution, and quota cooldowns because
 * AICore blocks background Prompt API calls.
 */
@SingleIn(AppScope::class)
class DossierLabelEnricher internal constructor(
  private val dossierRepository: DossierRepository,
  private val documentAskRepository: DocumentAskRepository,
  private val userPreferences: UserPreferencesRepository,
  private val appLifecycleMonitor: AppLifecycleMonitor,
  private val clockMillis: () -> Long,
) {

  @Inject
  constructor(
    dossierRepository: DossierRepository,
    documentAskRepository: DocumentAskRepository,
    userPreferences: UserPreferencesRepository,
    appLifecycleMonitor: AppLifecycleMonitor,
  ) : this(
    dossierRepository = dossierRepository,
    documentAskRepository = documentAskRepository,
    userPreferences = userPreferences,
    appLifecycleMonitor = appLifecycleMonitor,
    clockMillis = { System.currentTimeMillis() },
  )

  private val running = AtomicBoolean(false)
  private val cooldownUntilEpochMillis = AtomicLong(0L)

  suspend fun enrichAutoDossiers(maxDossiersPerRun: Int = DEFAULT_MAX_DOSSIERS_PER_RUN): Int {
    if (appLifecycleMonitor.state.value != AppLifecycleState.FOREGROUND) {
      logcat(LogPriority.DEBUG) { "Skipping dossier label enrichment; app not in foreground" }
      return 0
    }
    val nowMs = clockMillis()
    if (nowMs < cooldownUntilEpochMillis.get()) {
      logcat(LogPriority.DEBUG) { "Skipping dossier label enrichment; quota cooldown active" }
      return 0
    }
    if (!running.compareAndSet(false, true)) {
      logcat(LogPriority.DEBUG) { "Skipping dossier label enrichment; already running" }
      return 0
    }

    try {
      val startMark = TimeSource.Monotonic.markNow()
      if (!userPreferences.getPreferences().smartDossierLabelsEnabled) {
        logcat(LogPriority.DEBUG) { "Skipping dossier label enrichment; disabled in settings" }
        return 0
      }
      val availability = documentAskRepository.checkAvailability()
      if (availability !is LlmAvailability.Ready) {
        logcat(LogPriority.DEBUG) { "Skipping dossier label enrichment; LLM not ready ($availability)" }
        return 0
      }

      val candidates = dossierRepository.observeDossiers()
        .first()
        .filter { !it.isUserRenamed && !it.isLlmLabeled && !it.enrichmentAttempted }
        .take(maxDossiersPerRun.coerceAtLeast(0))
      if (candidates.isEmpty()) {
        logcat(LogPriority.DEBUG) { "Dossier label enrichment: no unlabeled auto dossiers" }
        return 0
      }

      var enriched = 0
      var attempted = 0
      for (dossier in candidates) {
        val result = if (appLifecycleMonitor.state.value != AppLifecycleState.FOREGROUND) {
          logcat(LogPriority.DEBUG) { "Stopping dossier label enrichment; app left foreground" }
          SuggestionResult.Stop
        } else {
          fetchSuggestion(dossier.documentIds)
        }
        if (result !is SuggestionResult.Ready) {
          break
        }

        attempted += 1
        if (!result.label.isNullOrBlank() && dossierRepository.applyEnrichedLabel(dossier.id, result.label)) {
          enriched += 1
        } else {
          dossierRepository.markEnrichmentAttempted(dossier.id)
        }
      }

      logcat(LogPriority.INFO) {
        "Dossier label enrichment completed: attempted=$attempted, enriched=$enriched, " +
          "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
      }
      return enriched
    } finally {
      running.set(false)
    }
  }

  private suspend fun fetchSuggestion(documentIds: List<DocumentId>): SuggestionResult {
    val context = dossierRepository.getLabelContext(documentIds)
    return try {
      SuggestionResult.Ready(
        documentAskRepository.suggestDossierLabel(
          documentTitles = context.documentTitles,
          excerpts = context.excerpts,
        ),
      )
    } catch (e: LlmBackgroundBlockedException) {
      logcat(LogPriority.INFO) {
        "Stopping dossier label enrichment; AICore blocked background use: ${e.message}"
      }
      SuggestionResult.Stop
    } catch (e: LlmQuotaExceededException) {
      val retryMs = e.retryDelayMillis.coerceAtLeast(0L)
      cooldownUntilEpochMillis.set(clockMillis() + retryMs)
      logcat(LogPriority.WARN) { "Stopping dossier label enrichment; quota cooldown retryMs=$retryMs" }
      SuggestionResult.Stop
    } catch (e: LlmTransientException) {
      logcat(LogPriority.WARN) { "Stopping dossier label enrichment after transient error: ${e.message}" }
      SuggestionResult.Stop
    }
  }

  private sealed interface SuggestionResult {
    data class Ready(val label: String?) : SuggestionResult
    data object Stop : SuggestionResult
  }

  companion object {
    const val DEFAULT_MAX_DOSSIERS_PER_RUN = 5
  }
}
