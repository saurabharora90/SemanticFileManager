package dev.bongballe.semanticfilemanager.work

import dev.bongballe.data.index.DossierRepository
import dev.bongballe.data.llm.DocumentAskRepository
import dev.bongballe.libs.model.LlmAvailability
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * Tier-2 charging+idle maintenance task that refines unlabeled automatic dossier names via the
 * on-device LLM while never overwriting user-renamed or already-enriched dossiers.
 */
@SingleIn(AppScope::class)
@Inject
class OvernightDossierEnricher(
  private val dossierRepository: DossierRepository,
  private val documentAskRepository: DocumentAskRepository,
) {

  @Suppress("TooGenericExceptionCaught")
  suspend fun enrichAutoDossiers(maxDossiersPerRun: Int = DEFAULT_MAX_DOSSIERS_PER_RUN): Int {
    val startMark = TimeSource.Monotonic.markNow()
    val availability = try {
      documentAskRepository.checkAvailability()
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: RuntimeException) {
      logcat(LogPriority.WARN) { "Skipping overnight enrichment; LLM availability check failed: ${e.asLog()}" }
      return 0
    }
    if (availability !is LlmAvailability.Ready) {
      logcat(LogPriority.DEBUG) { "Skipping overnight enrichment; LLM not ready ($availability)" }
      return 0
    }

    val candidates = dossierRepository.observeDossiers()
      .first()
      .filter { !it.isUserRenamed && !it.isLlmLabeled }
      .take(maxDossiersPerRun.coerceAtLeast(0))
    if (candidates.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Overnight enrichment: no unlabeled auto dossiers" }
      return 0
    }

    var enriched = 0
    for (dossier in candidates) {
      try {
        val context = dossierRepository.getLabelContext(dossier.documentIds)
        val suggested = documentAskRepository.suggestDossierLabel(
          documentTitles = context.documentTitles,
          excerpts = context.excerpts,
        )
        if (!suggested.isNullOrBlank() && dossierRepository.applyEnrichedLabel(dossier.id, suggested)) {
          enriched++
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: RuntimeException) {
        logcat(LogPriority.WARN) { "Overnight enrichment failed for dossier id=${dossier.id}: ${e.asLog()}" }
      }
    }

    logcat(LogPriority.INFO) {
      "Overnight enrichment completed: attempted=${candidates.size}, enriched=$enriched, " +
        "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    return enriched
  }

  companion object {
    const val DEFAULT_MAX_DOSSIERS_PER_RUN = 10
  }
}
