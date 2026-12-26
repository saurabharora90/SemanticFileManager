package dev.bongballe.libs.redact

import android.content.Context
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextLinks
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

internal data class DetectedEntitySpan(val kind: PiiKind, val matchedText: String, val confidence: Float)

internal interface SystemEntityClassifier {
  fun classify(text: String): List<DetectedEntitySpan>
}

/**
 * On-device entity classifier backed by Android's system [TextClassifier] (`TextClassificationManager`).
 * Complements [RegexPiiEntityDetector] by catching unstructured street addresses and regional phone
 * formats without requiring any network access or bundled model weights.
 */
@ContributesBinding(AppScope::class)
@Inject
internal class AndroidTextEntityClassifier(private val context: Context) : SystemEntityClassifier {

  override fun classify(text: String): List<DetectedEntitySpan> {
    if (text.isBlank()) return emptyList()
    val manager = context.getSystemService(TextClassificationManager::class.java) ?: return emptyList()
    val classifier = manager.textClassifier
    if (classifier === TextClassifier.NO_OP) return emptyList()

    val entityConfig = TextClassifier.EntityConfig.Builder()
      .setIncludedTypes(SUPPORTED_TYPES)
      .includeTypesFromTextClassifier(false)
      .build()
    val request = TextLinks.Request.Builder(text)
      .setEntityConfig(entityConfig)
      .build()

    val links = try {
      classifier.generateLinks(request)
    } catch (_: SecurityException) {
      return emptyList()
    } catch (_: IllegalStateException) {
      return emptyList()
    }

    return extractEntities(text, links)
  }

  private fun extractEntities(text: String, links: TextLinks): List<DetectedEntitySpan> {
    val results = mutableListOf<DetectedEntitySpan>()
    for (link in links.links) {
      val start = link.start.coerceIn(0, text.length)
      val end = link.end.coerceIn(start, text.length)
      if (end <= start) continue

      var bestKind: PiiKind? = null
      var bestScore = MIN_CONFIDENCE
      for (i in 0 until link.entityCount) {
        val entityType = link.getEntity(i)
        val kind = mapEntityType(entityType) ?: continue
        val score = link.getConfidenceScore(entityType)
        if (score >= bestScore) {
          bestScore = score
          bestKind = kind
        }
      }
      if (bestKind != null) {
        results.add(
          DetectedEntitySpan(
            kind = bestKind,
            matchedText = text.substring(start, end),
            confidence = bestScore,
          ),
        )
      }
    }
    return results
  }

  internal companion object {
    const val MIN_CONFIDENCE = 0.5f

    private val SUPPORTED_TYPES = listOf(
      TextClassifier.TYPE_ADDRESS,
      TextClassifier.TYPE_EMAIL,
      TextClassifier.TYPE_PHONE,
    )

    fun mapEntityType(entityType: String): PiiKind? = when (entityType) {
      TextClassifier.TYPE_ADDRESS -> PiiKind.ADDRESS
      TextClassifier.TYPE_EMAIL -> PiiKind.EMAIL
      TextClassifier.TYPE_PHONE -> PiiKind.PHONE
      else -> null
    }
  }
}
