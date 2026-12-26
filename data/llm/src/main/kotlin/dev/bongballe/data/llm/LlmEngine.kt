package dev.bongballe.data.llm

import android.app.ActivityManager
import android.content.Context
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import java.io.Closeable
import kotlin.coroutines.cancellation.CancellationException

internal interface LlmEngine : Closeable {
  suspend fun checkAvailability(): LlmAvailability
  suspend fun generate(prompt: String): String
}

internal class DeviceCapabilityChecker(private val context: Context) {

  fun hasSufficientRam(): Boolean {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return false
    val info = ActivityManager.MemoryInfo()
    manager.getMemoryInfo(info)
    return info.totalMem >= MIN_TIER2_RAM_BYTES
  }

  internal companion object {
    const val MIN_TIER2_RAM_BYTES = 6L * 1024L * 1024L * 1024L
  }
}

/**
 * On-device LLM engine backed by ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt`)
 * running Gemini Nano over AICore.
 *
 * Keeps the engine behind [LlmEngine] so a LiteRT-LM (Gemma 4 E2B Play AI pack) backend can be
 * swapped or layered without changing any caller in `:data:llm` or `:features:*`.
 */
internal class MlKitPromptLlmEngine(private val capabilityChecker: DeviceCapabilityChecker) : LlmEngine {

  private val client: GenerativeModel by lazy { Generation.getClient() }

  override suspend fun checkAvailability(): LlmAvailability {
    if (!capabilityChecker.hasSufficientRam()) {
      return LlmAvailability.Unavailable("Device RAM below Tier 2 minimum.")
    }
    return try {
      when (client.checkStatus()) {
        FeatureStatus.AVAILABLE -> LlmAvailability.Available(MODEL_NAME)
        FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> LlmAvailability.Downloadable
        else -> LlmAvailability.Unavailable("On-device GenAI Prompt model is unavailable.")
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      LlmAvailability.Unavailable("AICore GenAI Prompt service is unavailable.")
    }
  }

  override suspend fun generate(prompt: String): String {
    val status = checkAvailability()
    check(status is LlmAvailability.Available) {
      "On-device LLM is not ready: $status"
    }
    val response = client.generateContent(prompt)
    return response.candidates.firstOrNull()?.text?.trim().orEmpty()
  }

  override fun close() {
    client.close()
  }

  private companion object {
    const val MODEL_NAME = "gemini_nano_prompt_api"
  }
}
