package dev.bongballe.data.llm

import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.model.DocumentId
import dev.bongballe.libs.model.SearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test

class OnDeviceLlmServiceTest {

  private class FakeLlmEngine(
    private val availability: LlmAvailability = LlmAvailability.Available("fake_model"),
    private val respond: (String) -> String = { "" },
  ) : LlmEngine {
    var lastPrompt: String? = null
      private set
    var callCount: Int = 0
      private set

    override suspend fun checkAvailability(): LlmAvailability = availability

    override suspend fun generate(prompt: String): String {
      callCount++
      lastPrompt = prompt
      if (availability !is LlmAvailability.Available) error("Engine unavailable")
      return respond(prompt)
    }

    override fun close() = Unit
  }

  @Test
  fun answerQuestion_extractsValidCitationsAndIgnoresOutOfRangeIndices(): Unit = runBlocking {
    val engine = FakeLlmEngine {
      "Your renters insurance renews on Nov 15, 2026 [1] with a $500 deductible [2]. Ignored [9]."
    }
    val service = DefaultOnDeviceLlmService(engine, Dispatchers.Unconfined)
    val hits = listOf(
      SearchHit(
        documentId = DocumentId("Documents/renters_policy.pdf"),
        displayName = "renters_policy.pdf",
        pageNumber = 1,
        snippet = "Renewal date: Nov 15, 2026.",
        score = 0.92f,
        semanticScore = 0.9f,
        keywordScore = 0.95f,
      ),
      SearchHit(
        documentId = DocumentId("Documents/renters_schedule.pdf"),
        displayName = "renters_schedule.pdf",
        pageNumber = 2,
        snippet = "Deductible: $500 per occurrence.",
        score = 0.85f,
        semanticScore = 0.84f,
        keywordScore = 0.87f,
      ),
    )

    val answer = service.answerQuestion("When does renters insurance renew?", hits)

    assertThat(answer.isGrounded).isTrue()
    assertThat(answer.citations).hasSize(2)
    assertThat(answer.citations[0].documentId).isEqualTo(DocumentId("Documents/renters_policy.pdf"))
    assertThat(answer.citations[0].pageNumber).isEqualTo(1)
    assertThat(answer.citations[1].documentId).isEqualTo(DocumentId("Documents/renters_schedule.pdf"))
    assertThat(engine.lastPrompt).contains("[1] renters_policy.pdf (page 1):")
    assertThat(engine.lastPrompt).contains("[2] renters_schedule.pdf (page 2):")
  }

  @Test
  fun answerQuestion_emptyHitsSkipsEngineAndReturnsUngrounded(): Unit = runBlocking {
    val engine = FakeLlmEngine { "Should not be called" }
    val service = DefaultOnDeviceLlmService(engine, Dispatchers.Unconfined)

    val answer = service.answerQuestion("What is my wifi password?", emptyList())

    assertThat(answer.isGrounded).isFalse()
    assertThat(answer.citations).isEmpty()
    assertThat(engine.callCount).isEqualTo(0)
  }

  @Test
  fun refineDossierName_sanitizesQuotesAndFallsBackWhenUnavailable(): Unit = runBlocking {
    val readyEngine = FakeLlmEngine { "\"2025 Tax Filing.\"\nExtra explanation line." }
    val readyService = DefaultOnDeviceLlmService(readyEngine, Dispatchers.Unconfined)
    val refined = readyService.refineDossierName(
      currentName = "Tax W2 1099",
      documentSnippets = listOf("W2_2025.pdf" to "Wages and federal tax withheld"),
    )
    assertThat(refined).isEqualTo("2025 Tax Filing")

    val unavailableEngine = FakeLlmEngine(availability = LlmAvailability.Unavailable("Low RAM"))
    val fallbackService = DefaultOnDeviceLlmService(unavailableEngine, Dispatchers.Unconfined)
    val preserved = fallbackService.refineDossierName(
      currentName = "Tax W2 1099",
      documentSnippets = listOf("W2_2025.pdf" to "Wages"),
    )
    assertThat(preserved).isEqualTo("Tax W2 1099")
  }

  @Test
  fun compareDocuments_parsesSummaryAndBulletedKeyChanges(): Unit = runBlocking {
    val engine = FakeLlmEngine {
      """
      Monthly rent increased by $150 and pet deposit was removed.
      - Monthly rent rose from $2,200 to $2,350
      - Pet deposit changed from $300 to $0
      """.trimIndent()
    }
    val service = DefaultOnDeviceLlmService(engine, Dispatchers.Unconfined)

    val diff = service.compareDocuments(
      previousName = "Lease_2025.pdf",
      previousText = "Monthly rent: $2,200. Pet deposit: $300.",
      latestName = "Lease_2026.pdf",
      latestText = "Monthly rent: $2,350. Pet deposit: $0.",
    )

    assertThat(diff.summary).contains("$150")
    assertThat(diff.keyChanges).containsExactly(
      "Monthly rent rose from $2,200 to $2,350",
      "Pet deposit changed from $300 to $0",
    )
  }
}
