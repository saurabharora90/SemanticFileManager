package dev.bongballe.libs.redact

import android.content.Context
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.DocumentPage
import dev.bongballe.libs.model.TextBox
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

/**
 * Combines deterministic regex/Luhn PII detection with a single batched page-level
 * [SystemEntityClassifier] call dispatched off the main thread. Character offsets from the batched
 * text are mapped back onto every overlapping [TextBox], supporting multi-line street addresses
 * without per-line Binder IPC overhead.
 */
@ContributesBinding(AppScope::class)
class CompositePiiEntityDetector
internal constructor(
  private val regexDetector: RegexPiiEntityDetector,
  private val systemEntityClassifier: SystemEntityClassifier,
  private val defaultContext: CoroutineContext,
) : PiiEntityDetector {

  @Inject
  constructor(
    context: Context,
    @WithDispatcherType(DispatcherType.DEFAULT) defaultContext: CoroutineContext,
  ) : this(
    regexDetector = RegexPiiEntityDetector(),
    systemEntityClassifier = AndroidTextEntityClassifier(context),
    defaultContext = defaultContext,
  )

  override suspend fun detect(page: DocumentPage): List<RedactionRegion> =
    withContext(defaultContext) {
      if (page.textBoxes.isEmpty()) return@withContext emptyList()

      val regions = mutableListOf<RedactionRegion>()
      val regexMatchedBoxIndices = mutableSetOf<Int>()

      page.textBoxes.forEachIndexed { index, box ->
        val regexMatches = regexDetector.detectAllPii(box.text)
        if (regexMatches.isNotEmpty()) {
          regexMatchedBoxIndices.add(index)
          for ((kind, matchedText) in regexMatches) {
            regions.add(
              RedactionRegion(
                pageNumber = page.pageNumber,
                bounds = box.bounds,
                kind = kind,
                matchedText = matchedText,
              ),
            )
          }
        }
      }

      // Batch all page boxes into ONE string with offset tracking for a single IPC call.
      val (batchedText, boxSpans) = buildBatchedPageText(page.textBoxes)
      val systemSpans = systemEntityClassifier.classify(batchedText)
        .filter { it.confidence >= AndroidTextEntityClassifier.MIN_CONFIDENCE }

      val addedKeys = regions.mapTo(mutableSetOf()) { it.bounds to it.kind }
      for (span in systemSpans) {
        for (boxSpan in boxSpans) {
          val overlaps = boxSpan.start < span.endOffset && span.startOffset < boxSpan.end
          if (overlaps && boxSpan.boxIndex !in regexMatchedBoxIndices) {
            val box = page.textBoxes[boxSpan.boxIndex]
            val key = box.bounds to span.kind
            if (addedKeys.add(key)) {
              regions.add(
                RedactionRegion(
                  pageNumber = page.pageNumber,
                  bounds = box.bounds,
                  kind = span.kind,
                  matchedText = span.matchedText,
                ),
              )
            }
          }
        }
      }
      regions
    }

  private fun buildBatchedPageText(boxes: List<TextBox>): Pair<String, List<BoxOffsetSpan>> {
    val builder = StringBuilder()
    val spans = ArrayList<BoxOffsetSpan>(boxes.size)
    boxes.forEachIndexed { index, box ->
      if (index > 0) builder.append('\n')
      val start = builder.length
      builder.append(box.text)
      val end = builder.length
      spans.add(BoxOffsetSpan(boxIndex = index, start = start, end = end))
    }
    return builder.toString() to spans
  }

  private data class BoxOffsetSpan(val boxIndex: Int, val start: Int, val end: Int)
}
