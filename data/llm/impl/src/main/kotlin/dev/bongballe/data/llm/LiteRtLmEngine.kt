package dev.bongballe.data.llm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.LlmAvailability
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/**
 * In-process on-device LLM engine powered by LiteRT-LM (Gemma 4 E2B).
 *
 * Owns a single-thread background executor for [Engine] initialization, conversation execution,
 * and teardown; stores the [Engine] handle only after `initialize()` succeeds; serializes `close()`
 * onto the same executor before shutting it down so in-flight inference never races with native
 * teardown; and tries GPU before falling back to CPU.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class LiteRtLmEngine
internal constructor(
  private val modelFileProvider: () -> File,
  private val cacheDirProvider: () -> File,
  private val capabilityChecker: DeviceCapabilityChecker,
  private val ioContext: CoroutineContext = Dispatchers.IO,
  private val sleep: suspend (Long) -> Unit = { delay(it) },
) : LlmEngine {

  @Inject
  constructor(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    modelFileProvider = { File(File(context.filesDir, MODELS_DIR_NAME), DEFAULT_MODEL_FILENAME) },
    cacheDirProvider = { File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() } },
    capabilityChecker = DeviceCapabilityChecker(context),
    ioContext = ioContext,
  )

  private val engineExecutorLazy: Lazy<ExecutorService> = lazy {
    Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "litert-lm-engine").apply { isDaemon = true }
    }
  }
  private val engineDispatcher by lazy { engineExecutorLazy.value.asCoroutineDispatcher() }

  private val closed = AtomicBoolean(false)
  private var initializedEngine: Engine? = null

  @Volatile private var activeBackendName: String? = null

  override suspend fun checkAvailability(): LlmAvailability = withContext(ioContext) {
    if (!capabilityChecker.isTier2Supported()) {
      val ramGb = capabilityChecker.totalRamBytes() / 1_000_000_000.0
      logcat(LogPriority.DEBUG) { "LLM unsupported: RAM ${"%.1f".format(ramGb)} GB < 5.4 GB" }
      return@withContext LlmAvailability.DeviceUnsupported(
        reason = "Device RAM (${"%.1f".format(ramGb)} GB) is below the 5.4 GB minimum for Gemma 4 E2B.",
      )
    }
    val modelFile = modelFileProvider()
    if (!modelFile.exists() || modelFile.length() <= 0L) {
      logcat(LogPriority.DEBUG) { "LLM model missing at ${modelFile.absolutePath}" }
      return@withContext LlmAvailability.ModelNotInstalled(expectedPath = modelFile.absolutePath)
    }
    val backendLabel = activeBackendName ?: "GPU/CPU"
    logcat(LogPriority.DEBUG) { "LLM ready: backend=$backendLabel" }
    LlmAvailability.Ready(
      modelName = DEFAULT_MODEL_DISPLAY_NAME,
      backend = backendLabel,
    )
  }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun generate(prompt: String, maxOutputTokens: Int): String {
    check(!closed.get()) { "LiteRtLmEngine has already been closed." }
    val availability = checkAvailability()
    check(availability is LlmAvailability.Ready) {
      when (availability) {
        is LlmAvailability.ModelNotInstalled ->
          "On-device LLM model is not installed at ${availability.expectedPath}."
        is LlmAvailability.DeviceUnsupported -> availability.reason
        is LlmAvailability.Error -> availability.reason
        is LlmAvailability.Ready -> "Ready"
      }
    }

    val boundedMaxTokens = maxOutputTokens.coerceAtLeast(1)
    val startMark = TimeSource.Monotonic.markNow()
    logcat(LogPriority.DEBUG) {
      "LLM generate started: promptChars=${prompt.length}, maxOutputTokens=$boundedMaxTokens"
    }
    var attempt = 0
    while (true) {
      try {
        val output = withContext(engineDispatcher) {
          val engine = getOrInitializeEngineLocked(modelFileProvider(), cacheDirProvider())
          val config =
            ConversationConfig(
              samplerConfig = SamplerConfig(
                topK = SAMPLER_TOP_K,
                topP = SAMPLER_TOP_P,
                temperature = SAMPLER_TEMPERATURE,
              ),
            )
          engine.createConversation(config).use { conversation ->
            conversation.sendMessage(prompt, maxOutputToken = boundedMaxTokens).toString().trim()
          }
        }
        logcat(LogPriority.INFO) {
          "LLM generate completed: backend=$activeBackendName, outputChars=${output.length}, " +
            "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
        }
        return output
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: RuntimeException) {
        val isTransientBusy = e.message?.contains("busy", ignoreCase = true) == true
        if (!isTransientBusy || attempt >= MAX_BUSY_RETRIES) {
          logcat(LogPriority.ERROR) { "LLM generate failed: ${e.asLog()}" }
          throw e
        }
        attempt += 1
        val delayMs = BASE_BUSY_DELAY_MS shl (attempt - 1)
        logcat(LogPriority.WARN) { "LLM engine busy, retrying attempt=$attempt delayMs=$delayMs" }
        sleep(delayMs)
      }
    }
  }

  override fun close() {
    if (!closed.compareAndSet(false, true)) return
    if (!engineExecutorLazy.isInitialized()) return
    logcat(LogPriority.INFO) { "Closing LiteRtLmEngine" }
    val executor = engineExecutorLazy.value
    // Serialize native Engine.close() onto the single-thread engineExecutor so any in-flight
    // generate() finishes cleanly before teardown, then shut down the executor.
    try {
      executor.execute {
        val engineToClose = initializedEngine
        initializedEngine = null
        activeBackendName = null
        if (engineToClose != null) {
          try {
            engineToClose.close()
          } catch (_: IllegalStateException) {
            // Already closed.
          }
        }
      }
    } catch (_: RejectedExecutionException) {
      // Executor was already shutting down.
    } finally {
      executor.shutdown()
    }
  }

  @Suppress("TooGenericExceptionCaught")
  private fun getOrInitializeEngineLocked(modelFile: File, cacheDir: File): Engine {
    check(!closed.get()) { "LiteRtLmEngine has already been closed." }
    initializedEngine?.let { return it }

    val candidates = listOf(
      "GPU" to Backend.GPU(),
      "CPU" to Backend.CPU(),
    )
    var lastError: Throwable? = null
    for ((name, backend) in candidates) {
      val initStart = TimeSource.Monotonic.markNow()
      logcat(LogPriority.INFO) { "Initializing LiteRT-LM engine on backend=$name" }
      try {
        val config =
          EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = backend,
            cacheDir = cacheDir.absolutePath,
          )
        val engine = Engine(config)
        engine.initialize()
        initializedEngine = engine
        activeBackendName = name
        logcat(LogPriority.INFO) {
          "LiteRT-LM engine initialized on backend=$name, elapsedMs=${initStart.elapsedNow().inWholeMilliseconds}"
        }
        return engine
      } catch (t: Throwable) {
        // Per LiteRT-LM contract, do NOT call close() on an engine whose initialize() threw.
        logcat(LogPriority.WARN) { "LiteRT-LM $name init failed: ${t.asLog()}" }
        lastError = t
      }
    }
    logcat(LogPriority.ERROR) {
      "Failed to initialize LiteRT-LM engine on GPU and CPU: ${lastError?.asLog()}"
    }
    throw IllegalStateException(
      "Failed to initialize LiteRT-LM engine on GPU and CPU: ${lastError?.message}",
      lastError,
    )
  }

  companion object {
    const val MODELS_DIR_NAME = "models"
    const val DEFAULT_MODEL_FILENAME = "gemma-4-e2b.litertlm"
    const val DEFAULT_MODEL_DISPLAY_NAME = "Gemma 4 E2B (LiteRT-LM)"
    private const val CACHE_DIR_NAME = "litertlm_cache"
    private const val SAMPLER_TOP_K = 20
    private const val SAMPLER_TOP_P = 0.9
    private const val SAMPLER_TEMPERATURE = 0.2
    private const val MAX_BUSY_RETRIES = 2
    private const val BASE_BUSY_DELAY_MS = 400L
  }
}
