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
import logcat.LogPriority
import logcat.logcat

/**
 * Combines deterministic regex/Luhn PII detection with a single batched page-level
 * [SystemEntityClassifier] call dispatched off the main thread.
 *
 * Word-level [TextBox]es on the same visual line (overlapping vertical bounds) are joined with
 * `' '`, while distinct visual lines are separated by `'\n'`. Both regex and [SystemEntityClassifier]
 * run over the reconstructed page text, and matched character offsets are mapped back onto every
 * overlapping word [TextBox].
 */
@ContributesBinding(AppScope::class)
class CompositePiiEntityDetector
internal constructor(
  private val regexDetector: RegexPiiEntityDetector,
  private val systemEntityClassifier: SystemEntityClassifier,
  private val ioContext: CoroutineContext,
) : PiiEntityDetector {

  @Inject
  constructor(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    regexDetector = RegexPiiEntityDetector(),
    systemEntityClassifier = AndroidTextEntityClassifier(context),
    ioContext = ioContext,
  )

  override suspend fun detect(page: DocumentPage): List<RedactionRegion> =
    withContext(ioContext) {
      if (page.textBoxes.isEmpty()) return@withContext emptyList()

      val (batchedText, boxSpans) = buildBatchedPageText(page.textBoxes)
      val regexSpans = regexDetector.detectAllPiiSpans(batchedText)
      val systemSpans =
        systemEntityClassifier.classify(batchedText)
          .filter { it.confidence >= AndroidTextEntityClassifier.MIN_CONFIDENCE }

      val regions = mutableListOf<RedactionRegion>()
      val addedBounds = mutableSetOf<dev.bongballe.libs.model.NormalizedRect>()

      fun appendMappedSpans(spans: List<DetectedEntitySpan>) {
        for (span in spans) {
          val groupId = "p${page.pageNumber}:${span.kind.name}:${span.startOffset}:${span.endOffset}"
          for (boxSpan in boxSpans) {
            val overlaps = boxSpan.start < span.endOffset && span.startOffset < boxSpan.end
            if (overlaps) {
              val box = page.textBoxes[boxSpan.boxIndex]
              if (addedBounds.add(box.bounds)) {
                regions.add(
                  RedactionRegion(
                    pageNumber = page.pageNumber,
                    bounds = box.bounds,
                    kind = span.kind,
                    matchedText = span.matchedText,
                    groupId = groupId,
                  ),
                )
              }
            }
          }
        }
      }

      appendMappedSpans(regexSpans)
      appendMappedSpans(systemSpans)
      logcat(LogPriority.DEBUG) {
        val byKind = regions.groupingBy { it.kind }.eachCount()
        "PII detection page=${page.pageNumber}: boxes=${page.textBoxes.size}, " +
          "regex=${regexSpans.size}, system=${systemSpans.size}, regions=${regions.size}, kinds=$byKind"
      }
      regions
    }

  internal fun buildBatchedPageText(boxes: List<TextBox>): Pair<String, List<BoxOffsetSpan>> {
    val lines = groupIntoVisualLines(boxes)
    val builder = StringBuilder()
    val spans = ArrayList<BoxOffsetSpan>(boxes.size)

    lines.forEachIndexed { lineIndex, line ->
      if (lineIndex > 0) builder.append('\n')
      line.forEachIndexed { wordIndex, indexedBox ->
        if (wordIndex > 0) builder.append(' ')
        val start = builder.length
        builder.append(indexedBox.box.text)
        val end = builder.length
        spans.add(BoxOffsetSpan(boxIndex = indexedBox.index, start = start, end = end))
      }
    }
    return builder.toString() to spans
  }

  private fun groupIntoVisualLines(boxes: List<TextBox>): List<List<IndexedBox>> {
    val indexed = boxes.mapIndexed { idx, box -> IndexedBox(idx, box) }
    val lines = mutableListOf<MutableList<IndexedBox>>()

    for (entry in indexed) {
      val matchingLine = lines.firstOrNull { line -> isSameVisualLine(line.first().box, entry.box) }
      if (matchingLine != null) {
        matchingLine.add(entry)
      } else {
        lines.add(mutableListOf(entry))
      }
    }

    lines.forEach { line -> line.sortBy { it.box.bounds.left } }
    lines.sortBy { line -> line.minOf { it.box.bounds.top } }
    return lines
  }

  private fun isSameVisualLine(a: TextBox, b: TextBox): Boolean {
    val overlapTop = maxOf(a.bounds.top, b.bounds.top)
    val overlapBottom = minOf(a.bounds.bottom, b.bounds.bottom)
    val overlapHeight = (overlapBottom - overlapTop).coerceAtLeast(0f)
    val minHeight = minOf(a.bounds.bottom - a.bounds.top, b.bounds.bottom - b.bounds.top)
    return if (minHeight <= 0f) {
      overlapHeight > 0f
    } else {
      overlapHeight >= minHeight * SAME_LINE_VERTICAL_OVERLAP_RATIO
    }
  }

  internal data class BoxOffsetSpan(val boxIndex: Int, val start: Int, val end: Int)

  private data class IndexedBox(val index: Int, val box: TextBox)

  private companion object {
    const val SAME_LINE_VERTICAL_OVERLAP_RATIO = 0.5f
  }
}
