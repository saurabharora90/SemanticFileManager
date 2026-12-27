package dev.bongballe.data.llm

import dev.bongballe.libs.model.LlmAvailability

/**
 * Low-level on-device LLM inference contract backed by LiteRT-LM (Gemma 4 E2B). Runs in-process on
 * CPU/GPU so both foreground Ask queries and overnight WorkManager dossier labeling work offline.
 */
interface LlmEngine {
  suspend fun checkAvailability(): LlmAvailability

  suspend fun generate(prompt: String, maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS): String

  fun close()

  companion object {
    const val DEFAULT_MAX_OUTPUT_TOKENS = 512
  }
}
