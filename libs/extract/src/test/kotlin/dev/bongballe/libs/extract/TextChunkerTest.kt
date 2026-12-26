package dev.bongballe.libs.extract

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import org.junit.Assert.assertThrows
import org.junit.Test

class TextChunkerTest {

  private val chunker = TextChunker()
  private val docId = DocumentId("Documents/lease-2026.pdf")

  @Test
  fun skipsBlankPagesAndNumbersChunksMonotonicallyAcrossPages() {
    val pages = listOf(
      DocumentPage(1, "Page one content."),
      DocumentPage(2, "   \n\t  "),
      DocumentPage(3, "Page three content."),
    )

    val chunks = chunker.chunk(docId, pages)

    assertThat(chunks).hasSize(2)
    assertThat(chunks[0].pageNumber).isEqualTo(1)
    assertThat(chunks[0].chunkIndex).isEqualTo(0)
    assertThat(chunks[0].text).isEqualTo("Page one content.")

    assertThat(chunks[1].pageNumber).isEqualTo(3)
    assertThat(chunks[1].chunkIndex).isEqualTo(1)
    assertThat(chunks[1].text).isEqualTo("Page three content.")
  }

  @Test
  fun splitsLongPageAtNaturalBoundariesWithOverlap() {
    val text =
      "First sentence about monthly rent due on the first. " +
        "Second sentence about security deposit terms. " +
        "Third sentence about renewal notice sixty days prior. " +
        "Fourth sentence about pet addendum and parking."

    val chunks = chunker.chunk(
      documentId = docId,
      pages = listOf(DocumentPage(1, text)),
      maxChars = 110,
      overlapChars = 25,
    )

    assertThat(chunks.size).isAtLeast(2)
    assertThat(chunks.map { it.chunkIndex }).isEqualTo(chunks.indices.toList())
    for (chunk in chunks) {
      assertThat(chunk.text.length).isAtMost(110)
      assertThat(chunk.pageNumber).isEqualTo(1)
    }
    assertThat(chunks.first().text).startsWith("First sentence")
    assertThat(chunks.last().text).endsWith("parking.")
  }

  @Test
  fun neverSplitsUtf16SurrogatePairs() {
    // Each emoji is 2 UTF-16 code units; place them across odd boundaries to stress surrogate logic.
    val emojiRun = "a" + "📄".repeat(20) + "b"

    val chunks = chunker.chunk(
      documentId = docId,
      pages = listOf(DocumentPage(1, emojiRun)),
      maxChars = 10,
      overlapChars = 3,
    )

    assertThat(chunks.size).isGreaterThan(1)
    for (chunk in chunks) {
      assertNoUnpairedSurrogates(chunk.text)
    }
  }

  @Test
  fun longUnbrokenToken_terminatesCleanly() {
    val token = "x".repeat(250)

    val chunks = chunker.chunk(
      documentId = docId,
      pages = listOf(DocumentPage(1, token)),
      maxChars = 50,
      overlapChars = 10,
    )

    assertThat(chunks.size).isGreaterThan(4)
    assertThat(chunks.all { it.text.length <= 50 }).isTrue()
  }

  @Test
  fun validatesMaxCharsAndOverlapBounds() {
    val pages = listOf(DocumentPage(1, "hello"))

    assertThrows(IllegalArgumentException::class.java) {
      chunker.chunk(docId, pages, maxChars = 1, overlapChars = 0)
    }
    assertThrows(IllegalArgumentException::class.java) {
      chunker.chunk(docId, pages, maxChars = 10, overlapChars = -1)
    }
    assertThrows(IllegalArgumentException::class.java) {
      chunker.chunk(docId, pages, maxChars = 10, overlapChars = 10)
    }
  }

  private fun assertNoUnpairedSurrogates(value: String) {
    var i = 0
    while (i < value.length) {
      val c = value[i]
      if (Character.isHighSurrogate(c)) {
        assertThat(i + 1).isLessThan(value.length)
        assertThat(Character.isLowSurrogate(value[i + 1])).isTrue()
        i += 2
      } else {
        assertThat(Character.isLowSurrogate(c)).isFalse()
        i += 1
      }
    }
  }
}
