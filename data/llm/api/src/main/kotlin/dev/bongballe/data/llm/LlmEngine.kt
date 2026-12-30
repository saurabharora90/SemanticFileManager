package dev.bongballe.data.llm

import dev.bongballe.libs.model.LlmAvailability

/**
 * Thrown when an on-device LLM backend hits a transient battery or rate quota limit (such as
 * AICore `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`), signaling callers to cool down instead of retrying
 * in a loop.
 */
class LlmQuotaExceededException(message: String, val retryDelayMillis: Long, cause: Throwable? = null) :
  RuntimeException(message, cause)

/**
 * Thrown when AICore rejects an on-device LLM request because the app is not in the foreground
 * (`BACKGROUND_USE_BLOCKED`).
 */
class LlmBackgroundBlockedException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Thrown on transient on-device LLM failures (such as temporary AICore disconnects, `BUSY` after
 * retries, or model download not yet finished).
 */
class LlmTransientException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Low-level on-device LLM inference contract backed by Gemini Nano via Android AICore (ML Kit
 * GenAI Prompt API). Intended for foreground interactive Ask queries and lightweight label
 * refinement with zero per-app model weights.
 */
interface LlmEngine {
  suspend fun checkAvailability(): LlmAvailability

  suspend fun prepareModel(): LlmAvailability

  suspend fun generate(prompt: String, maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS): String

  fun close()

  companion object {
    const val DEFAULT_MAX_OUTPUT_TOKENS = 512
  }
}
