package dev.bongballe.libs.redact

import android.content.Context
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextLinks
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal data class DetectedEntitySpan(
  val kind: PiiKind,
  val matchedText: String,
  val startOffset: Int,
  val endOffset: Int,
  val confidence: Float,
)

internal interface SystemEntityClassifier {
  fun classify(text: String): List<DetectedEntitySpan>
}

/**
 * On-device entity classifier backed by Android's system [TextClassifier] (`TextClassificationManager`).
 *
 * Trust boundary note: `TextClassificationManager` dispatches over Binder IPC to the device's
 * system `TextClassifierService` (typically AOSP/Android System Intelligence on stock Android, or
 * an OEM-provided service on custom ROMs). All inputs are batched into a single page-level call
 * on a background dispatcher, and any Binder/IPC [RuntimeException] degrades gracefully to empty.
 */
internal class AndroidTextEntityClassifier(private val context: Context) : SystemEntityClassifier {

  @Suppress("TooGenericExceptionCaught")
  override fun classify(text: String): List<DetectedEntitySpan> {
    if (text.isBlank()) return emptyList()
    val manager = context.getSystemService(TextClassificationManager::class.java)
    if (manager == null) {
      logcat(LogPriority.DEBUG) { "TextClassificationManager unavailable on this device" }
      return emptyList()
    }
    val classifier = manager.textClassifier
    if (classifier === TextClassifier.NO_OP) {
      logcat(LogPriority.DEBUG) { "System TextClassifier is NO_OP" }
      return emptyList()
    }

    val entityConfig = TextClassifier.EntityConfig.Builder()
      .setIncludedTypes(SUPPORTED_TYPES)
      .includeTypesFromTextClassifier(false)
      .build()
    val request = TextLinks.Request.Builder(text)
      .setEntityConfig(entityConfig)
      .build()

    val links = try {
      classifier.generateLinks(request)
    } catch (e: RuntimeException) {
      logcat(LogPriority.WARN) { "System TextClassifier failed: ${e.asLog()}" }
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
            startOffset = start,
            endOffset = end,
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
