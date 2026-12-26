package dev.bongballe.libs.extract

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.DocumentPage
import org.junit.Assert.assertThrows
import org.junit.Test

class TextChunkerTest {

  private val chunker = TextChunker()
  private val docId = DocumentId("Documents/lease.pdf")

  @Test
  fun shortPage_emitsSingleChunkWithPreservedPageNumber() {
    val chunks = chunker.chunk(
      documentId = docId,
      pages = listOf(DocumentPage(pageNumber = 3, text = "  Monthly rent is $2,200.  ")),
    )

    assertThat(chunks).hasSize(1)
    assertThat(chunks[0].pageNumber).isEqualTo(3)
    assertThat(chunks[0].chunkIndex).isEqualTo(0)
    assertThat(chunks[0].text).isEqualTo("Monthly rent is $2,200.")
  }

  @Test
  fun blankPages_areSkippedAndIndicesRemainContiguous() {
    val chunks = chunker.chunk(
      documentId = docId,
      pages = listOf(
        DocumentPage(pageNumber = 1, text = "   \n\t "),
        DocumentPage(pageNumber = 2, text = "Page two content."),
        DocumentPage(pageNumber = 3, text = ""),
        DocumentPage(pageNumber = 4, text = "Page four content."),
      ),
    )

    assertThat(chunks.map { it.pageNumber to it.chunkIndex }).containsExactly(2 to 0, 4 to 1).inOrder()
  }

  @Test
  fun longText_splitsWithWordBoundaryOverlapAndNeverSplitsSurrogatePairs() {
    val emoji = "\uD83D\uDCC4" // 📄
    val text = "Agreement $emoji clause covering residential lease obligations and renewal deadlines " +
      "with clear termination notice requirements for all tenants."

    val chunks = chunker.chunk(
      documentId = docId,
      pages = listOf(DocumentPage(pageNumber = 1, text = text)),
      maxChars = 60,
      overlapChars = 15,
    )

    assertThat(chunks.size).isGreaterThan(1)
    chunks.forEach { chunk ->
      assertThat(chunk.text.length).isAtMost(60)
      assertThat(Character.isHighSurrogate(chunk.text.last())).isFalse()
      assertThat(Character.isLowSurrogate(chunk.text.first())).isFalse()
    }
    // Every chunk after the first must start on a whole word from the original text.
    val originalWords = text.split(' ').toSet()
    chunks.drop(1).forEach { chunk ->
      val firstWord = chunk.text.substringBefore(' ')
      assertThat(originalWords).contains(firstWord)
    }
  }

  @Test
  fun invalidArguments_throwIllegalArgumentException() {
    assertThrows(IllegalArgumentException::class.java) {
      chunker.chunk(docId, emptyList(), maxChars = 1)
    }
    assertThrows(IllegalArgumentException::class.java) {
      chunker.chunk(docId, emptyList(), maxChars = 10, overlapChars = 10)
    }
  }
}
