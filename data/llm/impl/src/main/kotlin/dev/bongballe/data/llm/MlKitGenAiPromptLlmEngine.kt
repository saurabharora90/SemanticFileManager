package dev.bongballe.data.llm

import android.os.RemoteException
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.ExperimentalGenAiApi
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generateTypedContentRequest
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.bongballe.libs.model.LlmAvailability
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

private const val LOG_TAG = "MlKitPromptLlmEngine"

/**
 * Abstraction over ML Kit's [GenerativeModel] so JVM tests can supply pure fakes without mocks.
 */
internal interface PromptModelClient : AutoCloseable {
  suspend fun checkStatus(): Int
  fun download(): Flow<DownloadStatus>
  suspend fun warmup()
  suspend fun getBaseModelName(): String
  suspend fun getTokenLimit(): Int
  suspend fun countTokens(prompt: String, maxOutputTokens: Int): Int
  suspend fun generateContent(prompt: String, maxOutputTokens: Int): String
  suspend fun isStructuredOutputSupported(): Boolean = false
  suspend fun countStructuredAskTokens(prompt: String, maxOutputTokens: Int): Int =
    countTokens(prompt, maxOutputTokens)
  suspend fun generateStructuredAsk(prompt: String, maxOutputTokens: Int): GenerableAskResponse? = null
}

@OptIn(ExperimentalGenAiApi::class)
private class MlKitPromptModelClient(private val model: GenerativeModel) : PromptModelClient {
  override suspend fun checkStatus(): Int = model.checkStatus()

  override fun download(): Flow<DownloadStatus> = model.download()

  override suspend fun warmup() {
    model.warmup()
  }

  override suspend fun getBaseModelName(): String = model.getBaseModelName()

  override suspend fun getTokenLimit(): Int = model.getTokenLimit()

  override suspend fun countTokens(prompt: String, maxOutputTokens: Int): Int =
    model.countTokens(buildRequest(prompt, maxOutputTokens)).totalTokens

  override suspend fun generateContent(prompt: String, maxOutputTokens: Int): String =
    model.generateContent(buildRequest(prompt, maxOutputTokens))
      .candidates
      .firstOrNull()
      ?.text
      .orEmpty()
      .trim()

  override suspend fun isStructuredOutputSupported(): Boolean = try {
    Feature.STRUCTURED_OUTPUT in model.getAvailableFeatures()
  } catch (e: GenAiException) {
    if (
      e.errorCode == GenAiException.ErrorCode.NOT_SUPPORTED ||
      e.errorCode == GenAiException.ErrorCode.FEATURE_NOT_FOUND
    ) {
      false
    } else {
      throw e
    }
  }

  override suspend fun countStructuredAskTokens(prompt: String, maxOutputTokens: Int): Int {
    val typedRequest = generateTypedContentRequest(
      generateContentRequest = buildRequest(prompt, maxOutputTokens),
      outputClass = GenerableAskResponse::class,
    )
    return model.countTokens(typedRequest).totalTokens
  }

  override suspend fun generateStructuredAsk(prompt: String, maxOutputTokens: Int): GenerableAskResponse? {
    val typedRequest = generateTypedContentRequest(
      generateContentRequest = buildRequest(prompt, maxOutputTokens),
      outputClass = GenerableAskResponse::class,
    )
    val candidate = model.generateContent(typedRequest).candidates.firstOrNull()
    val parsed = candidate?.response
    if (parsed == null) {
      logcat(LogPriority.WARN, tag = LOG_TAG) {
        "Gemini Nano structured output returned null response (finishReason=${candidate?.finishReason})"
      }
    }
    return parsed
  }

  override fun close() {
    model.close()
  }

  private fun buildRequest(prompt: String, maxOutputTokens: Int) =
    generateContentRequest(TextPart(prompt.ifBlank { " " })) {
      temperature = SAMPLER_TEMPERATURE
      topK = SAMPLER_TOP_K
      topP = SAMPLER_TOP_P
      this.maxOutputTokens = maxOutputTokens
      candidateCount = 1
    }

  private companion object {
    const val SAMPLER_TEMPERATURE = 0.2f
    const val SAMPLER_TOP_K = 20
    const val SAMPLER_TOP_P = 0.9f
  }
}

/**
 * On-device LLM engine powered by shared system-managed Gemini Nano via Android AICore (ML Kit
 * GenAI Prompt API). Zero per-app model weights are bundled or downloaded into app storage.
 *
 * Coordinates client acquisition and teardown with a lock-free [AtomicReference] state machine,
 * single-flight [CompletableDeferred], and per-client structured-concurrency lease ([Job] close
 * signal + [SupervisorJob] drain barrier) so non-blocking callers (`allowDownload = false`) never
 * stall behind downloads and `close()` cancels in-flight calls cleanly before releasing native
 * handles.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<LlmEngine>())
class MlKitGenAiPromptLlmEngine internal constructor(
  private val ioContext: CoroutineContext = Dispatchers.IO,
  private val sleep: suspend (Long) -> Unit = { delay(it) },
  private val clientFactory: () -> PromptModelClient = { MlKitPromptModelClient(Generation.getClient()) },
) : LlmEngine,
  AutoCloseable {

  @Inject
  constructor(
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ) : this(
    ioContext = ioContext,
    sleep = { delay(it) },
    clientFactory = { MlKitPromptModelClient(Generation.getClient()) },
  )

  private val state = AtomicReference<ClientState>(ClientState.Empty)

  override suspend fun checkAvailability(): LlmAvailability = withContext(ioContext) {
    val current: ClientState = state.get()
    when (current) {
      is ClientState.Ready -> return@withContext LlmAvailability.Ready(current.loaded.modelName)
      is ClientState.Acquiring -> if (current.allowDownload) return@withContext LlmAvailability.Downloading
      ClientState.Empty -> Unit
    }

    val probe = clientFactory()
    try {
      when (val status = probe.checkStatus()) {
        FeatureStatus.AVAILABLE -> {
          val rawName = readBaseModelNameOrNull(probe)
          LlmAvailability.Ready(formatDisplayModelName(rawName))
        }
        FeatureStatus.DOWNLOADABLE -> LlmAvailability.Downloadable
        FeatureStatus.DOWNLOADING -> LlmAvailability.Downloading
        FeatureStatus.UNAVAILABLE -> LlmAvailability.Unavailable(UNAVAILABLE_REASON)
        else -> LlmAvailability.Error("Unexpected on-device model status: $status")
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: GenAiException) {
      mapProbeGenAiException(e)
    } catch (e: RemoteException) {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Gemini Nano availability probe failed: ${e.asLog()}" }
      LlmAvailability.Error("Android AICore is temporarily unavailable.")
    } finally {
      probe.closeQuietly()
    }
  }

  override suspend fun prepareModel(): LlmAvailability = withContext(ioContext) {
    when (val outcome = acquireClient(allowDownload = true)) {
      is AcquireOutcome.Ready -> LlmAvailability.Ready(outcome.loaded.modelName)
      AcquireOutcome.Downloadable -> LlmAvailability.Downloadable
      AcquireOutcome.Downloading -> LlmAvailability.Downloading
      AcquireOutcome.Unavailable -> LlmAvailability.Unavailable(UNAVAILABLE_REASON)
      is AcquireOutcome.QuotaExceeded -> LlmAvailability.Error("On-device AI quota temporarily exceeded.")
      is AcquireOutcome.BackgroundBlocked ->
        LlmAvailability.Error("Keep the app open while preparing Gemini Nano.")
      is AcquireOutcome.TransientError -> LlmAvailability.Error(formatTransientReason(outcome.cause))
      AcquireOutcome.Retry -> LlmAvailability.Error("Gemini Nano preparation was interrupted. Please try again.")
    }
  }

  override suspend fun generate(prompt: String, maxOutputTokens: Int): String = withContext(ioContext) {
    val loaded = requireReadyClient()
    val boundedMaxTokens = maxOutputTokens.coerceAtLeast(1)
    val startMark = TimeSource.Monotonic.markNow()
    logcat(LogPriority.DEBUG, tag = LOG_TAG) {
      "Gemini Nano generate started: promptChars=${prompt.length}, maxOutputTokens=$boundedMaxTokens"
    }
    val result = loaded.withLease(
      onClosed = { ce ->
        throw LlmTransientException("Gemini Nano client was closed during inference.", ce)
      },
    ) { client ->
      executeWithBudgetAndRetry(
        client = client,
        rawPrompt = prompt,
        requestedMaxOutputTokens = boundedMaxTokens,
        operationLabel = "generate",
        countTokensFn = { c, text, maxOut -> c.countTokens(text, maxOut) },
        executeFn = { c, text, maxOut -> c.generateContent(text, maxOut).trim() },
      )
    }
    val output = (result as BudgetedExecutionResult.Success).value
    logcat(LogPriority.INFO, tag = LOG_TAG) {
      "Gemini Nano generate completed: model=${loaded.modelName}, outputChars=${output.length}, " +
        "elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    output
  }

  override suspend fun generateStructuredAsk(
    prompt: String,
    maxOutputTokens: Int,
  ): StructuredAskResult = withContext(ioContext) {
    val loaded = requireReadyClient()
    val boundedMaxTokens = maxOutputTokens.coerceAtLeast(1)
    val startMark = TimeSource.Monotonic.markNow()
    logcat(LogPriority.DEBUG, tag = LOG_TAG) {
      "Gemini Nano structured Ask started: promptChars=${prompt.length}, maxOutputTokens=$boundedMaxTokens"
    }
    val outcome = loaded.withLease(
      onClosed = { ce ->
        throw LlmTransientException("Gemini Nano client was closed during inference.", ce)
      },
    ) { client ->
      if (!isStructuredOutputAvailable(client)) {
        logcat(LogPriority.DEBUG, tag = LOG_TAG) {
          "Structured output not available on ${loaded.modelName}; falling back to JSON prompt"
        }
        return@withLease StructuredAskResult.Unsupported
      }
      when (
        val execution = executeWithBudgetAndRetry(
          client = client,
          rawPrompt = prompt,
          requestedMaxOutputTokens = boundedMaxTokens,
          operationLabel = "structured Ask",
          fallbackErrorCodes = STRUCTURED_FALLBACK_ERROR_CODES,
          countTokensFn = { c, text, maxOut -> c.countStructuredAskTokens(text, maxOut) },
          executeFn = { c, text, maxOut -> c.generateStructuredAsk(text, maxOut) },
        )
      ) {
        is BudgetedExecutionResult.FallbackBeforeInference -> {
          logcat(LogPriority.WARN, tag = LOG_TAG) {
            "Structured output unsupported during token budgeting (errorCode=${execution.errorCode})"
          }
          StructuredAskResult.Unsupported
        }
        is BudgetedExecutionResult.FallbackDuringInference -> {
          logcat(LogPriority.WARN, tag = LOG_TAG) {
            "Structured output failed during inference (errorCode=${execution.errorCode})"
          }
          StructuredAskResult.Failed
        }
        is BudgetedExecutionResult.Success -> {
          val mapped = execution.value?.toAskUiResponseOrNull()
          if (mapped != null) StructuredAskResult.Success(mapped) else StructuredAskResult.Failed
        }
      }
    }
    val cardCount = (outcome as? StructuredAskResult.Success)?.response?.cards?.size ?: 0
    logcat(LogPriority.INFO, tag = LOG_TAG) {
      "Gemini Nano structured Ask completed: model=${loaded.modelName}, outcome=${outcome.logName}, " +
        "cards=$cardCount, elapsedMs=${startMark.elapsedNow().inWholeMilliseconds}"
    }
    outcome
  }

  private suspend fun requireReadyClient(): LoadedClient = when (val outcome = acquireClient(allowDownload = false)) {
    is AcquireOutcome.Ready -> outcome.loaded
    AcquireOutcome.Downloadable,
    AcquireOutcome.Downloading,
    -> throw LlmTransientException("Gemini Nano is not ready yet.")
    AcquireOutcome.Unavailable -> error(UNAVAILABLE_REASON)
    is AcquireOutcome.QuotaExceeded -> throw outcome.exception
    is AcquireOutcome.BackgroundBlocked -> throw outcome.exception
    is AcquireOutcome.TransientError ->
      throw LlmTransientException("Gemini Nano is transiently unavailable.", outcome.cause)
    AcquireOutcome.Retry -> throw LlmTransientException("Gemini Nano initialization was interrupted.")
  }

  override fun close() {
    val previous: ClientState = state.getAndSet(ClientState.Empty)
    when (previous) {
      is ClientState.Ready -> previous.loaded.close()
      is ClientState.Acquiring,
      ClientState.Empty,
      -> Unit
    }
  }

  private class LoadedClient(val client: PromptModelClient, val modelName: String) {
    private val closeSignal = Job()
    private val drainJob = SupervisorJob()

    init {
      drainJob.invokeOnCompletion { client.closeQuietly() }
    }

    suspend fun <T> withLease(
      onClosed: (CancellationException) -> Nothing,
      block: suspend (PromptModelClient) -> T,
    ): T {
      val lease = Job(parent = drainJob)
      return try {
        if (closeSignal.isCancelled) {
          onClosed(CancellationException("Gemini Nano client was closed."))
        }
        coroutineScope {
          val scopeJob = coroutineContext.job
          val closeHandle = closeSignal.invokeOnCompletion { cause ->
            if (cause != null) {
              scopeJob.cancel(
                cause as? CancellationException
                  ?: CancellationException("Gemini Nano client was closed.", cause),
              )
            }
          }
          try {
            ensureActive()
            val result = block(client)
            ensureActive()
            result
          } finally {
            closeHandle.dispose()
          }
        }
      } catch (ce: CancellationException) {
        if (coroutineContext.isActive && closeSignal.isCancelled) {
          onClosed(ce)
        }
        throw ce
      } finally {
        lease.complete()
      }
    }

    fun close() {
      closeSignal.cancel()
      drainJob.complete()
    }
  }

  private sealed interface AcquireOutcome {
    data class Ready(val loaded: LoadedClient) : AcquireOutcome
    data object Downloadable : AcquireOutcome
    data object Downloading : AcquireOutcome
    data object Unavailable : AcquireOutcome
    data class QuotaExceeded(val exception: LlmQuotaExceededException) : AcquireOutcome
    data class BackgroundBlocked(val exception: LlmBackgroundBlockedException) : AcquireOutcome
    data class TransientError(val cause: Throwable? = null) : AcquireOutcome
    data object Retry : AcquireOutcome
  }

  private sealed interface ClientState {
    data object Empty : ClientState
    data class Acquiring(val allowDownload: Boolean, val deferred: CompletableDeferred<AcquireOutcome>) : ClientState
    data class Ready(val loaded: LoadedClient) : ClientState
  }

  private suspend fun acquireClient(allowDownload: Boolean): AcquireOutcome {
    while (true) {
      val current: ClientState = state.get()
      when (current) {
        is ClientState.Ready -> return AcquireOutcome.Ready(current.loaded)
        is ClientState.Acquiring -> {
          if (!allowDownload && current.allowDownload) {
            return AcquireOutcome.Downloading
          }
          val outcome = current.deferred.await()
          val shouldRetry = outcome is AcquireOutcome.Retry ||
            (allowDownload && (outcome is AcquireOutcome.Downloadable || outcome is AcquireOutcome.Downloading))
          if (!shouldRetry) {
            return outcome
          }
        }
        ClientState.Empty -> {
          val acquiring = ClientState.Acquiring(
            allowDownload = allowDownload,
            deferred = CompletableDeferred(),
          )
          if (state.compareAndSet(ClientState.Empty, acquiring)) {
            return runAcquisition(acquiring, allowDownload)
          }
        }
      }
    }
  }

  private suspend fun runAcquisition(
    acquiring: ClientState.Acquiring,
    allowDownload: Boolean,
  ): AcquireOutcome {
    var published = false
    try {
      val outcome = acquireReadyClient(allowDownload = allowDownload)
      if (outcome is AcquireOutcome.Ready) {
        return if (state.compareAndSet(acquiring, ClientState.Ready(outcome.loaded))) {
          published = true
          acquiring.deferred.complete(outcome)
          outcome
        } else {
          outcome.loaded.close()
          val raced = AcquireOutcome.TransientError()
          published = true
          acquiring.deferred.complete(raced)
          raced
        }
      }
      state.compareAndSet(acquiring, ClientState.Empty)
      published = true
      acquiring.deferred.complete(outcome)
      return outcome
    } catch (ce: CancellationException) {
      state.compareAndSet(acquiring, ClientState.Empty)
      published = true
      acquiring.deferred.complete(AcquireOutcome.Retry)
      throw ce
    } finally {
      if (!published) {
        state.compareAndSet(acquiring, ClientState.Empty)
        acquiring.deferred.complete(AcquireOutcome.Retry)
      }
    }
  }

  private suspend fun acquireReadyClient(allowDownload: Boolean): AcquireOutcome {
    val client = clientFactory()
    var retained = false
    return try {
      val statusOutcome = ensureModelReady(client, allowDownload)
      if (statusOutcome != null) {
        return statusOutcome
      }
      val displayName = formatDisplayModelName(readBaseModelNameOrNull(client))
      logcat(LogPriority.INFO, tag = LOG_TAG) { "Acquired Gemini Nano client: model=$displayName" }
      val loaded = LoadedClient(client = client, modelName = displayName)
      retained = true
      AcquireOutcome.Ready(loaded)
    } catch (ce: CancellationException) {
      throw ce
    } catch (qe: LlmQuotaExceededException) {
      AcquireOutcome.QuotaExceeded(qe)
    } catch (be: LlmBackgroundBlockedException) {
      AcquireOutcome.BackgroundBlocked(be)
    } catch (e: GenAiException) {
      logcat(LogPriority.WARN, tag = LOG_TAG) {
        "Gemini Nano acquisition failed (errorCode=${e.errorCode}): ${e.asLog()}"
      }
      mapAcquireGenAiException(e)
    } catch (e: RemoteException) {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Gemini Nano acquisition RemoteException: ${e.asLog()}" }
      AcquireOutcome.TransientError(e)
    } finally {
      if (!retained) {
        client.closeQuietly()
      }
    }
  }

  private suspend fun ensureModelReady(
    client: PromptModelClient,
    allowDownload: Boolean,
  ): AcquireOutcome? = when (val initialStatus = client.checkStatus()) {
    FeatureStatus.AVAILABLE -> {
      logcat(LogPriority.INFO, tag = LOG_TAG) { "Warming up Gemini Nano model" }
      client.warmup()
      null
    }
    FeatureStatus.DOWNLOADABLE,
    FeatureStatus.DOWNLOADING,
    -> {
      if (!allowDownload) {
        logcat(LogPriority.DEBUG, tag = LOG_TAG) {
          "Skipping Gemini Nano download on non-blocking call (status=$initialStatus)"
        }
        if (initialStatus == FeatureStatus.DOWNLOADING) AcquireOutcome.Downloading else AcquireOutcome.Downloadable
      } else {
        logcat(LogPriority.INFO, tag = LOG_TAG) { "Preparing Gemini Nano via Android AICore (status=$initialStatus)" }
        client.download().collect { downloadStatus ->
          if (downloadStatus is DownloadStatus.DownloadFailed) {
            throw downloadStatus.e
          }
        }
        logcat(LogPriority.INFO, tag = LOG_TAG) { "Gemini Nano download complete; warming up" }
        client.warmup()
        null
      }
    }
    FeatureStatus.UNAVAILABLE -> {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Gemini Nano unavailable on this device" }
      AcquireOutcome.Unavailable
    }
    else -> {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Gemini Nano returned unexpected status=$initialStatus" }
      AcquireOutcome.TransientError()
    }
  }

  private suspend fun isStructuredOutputAvailable(client: PromptModelClient): Boolean = try {
    client.isStructuredOutputSupported()
  } catch (ce: CancellationException) {
    throw ce
  } catch (e: GenAiException) {
    throw translateGenerationGenAiException(e)
  } catch (e: RemoteException) {
    logcat(LogPriority.WARN, tag = LOG_TAG) { "Gemini Nano structured output probe failed: ${e.asLog()}" }
    throw LlmTransientException("Android AICore connection interrupted.", e)
  }

  private sealed interface BudgetedExecutionResult<out T> {
    data class Success<T>(val value: T) : BudgetedExecutionResult<T>
    data class FallbackBeforeInference(val errorCode: Int) : BudgetedExecutionResult<Nothing>
    data class FallbackDuringInference(val errorCode: Int) : BudgetedExecutionResult<Nothing>
  }

  private sealed interface BudgetResult {
    data class Ready(val budgeted: BudgetedPrompt) : BudgetResult
    data class Fallback(val errorCode: Int) : BudgetResult
  }

  private suspend fun <T> executeWithBudgetAndRetry(
    client: PromptModelClient,
    rawPrompt: String,
    requestedMaxOutputTokens: Int,
    operationLabel: String,
    countTokensFn: suspend (PromptModelClient, String, Int) -> Int,
    executeFn: suspend (PromptModelClient, String, Int) -> T,
    fallbackErrorCodes: Set<Int> = emptySet(),
  ): BudgetedExecutionResult<T> {
    val budgetResult = trimToTokenBudget(
      client = client,
      rawPrompt = rawPrompt,
      requestedMaxOutputTokens = requestedMaxOutputTokens,
      countTokensFn = countTokensFn,
      fallbackErrorCodes = fallbackErrorCodes,
    )
    val budgeted = when (budgetResult) {
      is BudgetResult.Ready -> budgetResult.budgeted
      is BudgetResult.Fallback -> return BudgetedExecutionResult.FallbackBeforeInference(budgetResult.errorCode)
    }
    var candidate = budgeted.text
    val maxOutputTokens = budgeted.effectiveMaxOutputTokens
    val budgetConfirmed = budgeted.budgetConfirmed

    var busyAttempts = 0
    var overflowAttempts = 0
    while (true) {
      try {
        return BudgetedExecutionResult.Success(executeFn(client, candidate, maxOutputTokens))
      } catch (e: GenAiException) {
        when {
          e.errorCode in fallbackErrorCodes -> {
            return BudgetedExecutionResult.FallbackDuringInference(e.errorCode)
          }
          e.errorCode == GenAiException.ErrorCode.BUSY && busyAttempts < MAX_BUSY_RETRIES -> {
            val retryMs = extractRetryDelayMillis(e) ?: (BASE_BUSY_DELAY_MS shl busyAttempts)
            busyAttempts += 1
            logcat(LogPriority.WARN, tag = LOG_TAG) {
              "Gemini Nano BUSY ($operationLabel), retry attempt=$busyAttempts delayMs=$retryMs"
            }
            sleep(retryMs)
          }
          e.errorCode == GenAiException.ErrorCode.REQUEST_TOO_LARGE &&
            canShrinkAfterOverflow(budgetConfirmed, candidate.length, overflowAttempts) -> {
            overflowAttempts += 1
            val nextLength = (candidate.length * 3) / 4
            logcat(LogPriority.WARN, tag = LOG_TAG) {
              "Gemini Nano REQUEST_TOO_LARGE ($operationLabel), shrink attempt=$overflowAttempts " +
                "fromChars=${candidate.length} toChars=$nextLength"
            }
            candidate = truncateSurrogateSafe(candidate, nextLength)
          }
          else -> throw translateGenerationGenAiException(e)
        }
      } catch (e: RemoteException) {
        logcat(LogPriority.WARN, tag = LOG_TAG) { "Gemini Nano $operationLabel RemoteException: ${e.asLog()}" }
        throw LlmTransientException("Android AICore connection interrupted.", e)
      }
    }
  }

  private suspend fun trimToTokenBudget(
    client: PromptModelClient,
    rawPrompt: String,
    requestedMaxOutputTokens: Int,
    countTokensFn: suspend (PromptModelClient, String, Int) -> Int,
    fallbackErrorCodes: Set<Int>,
  ): BudgetResult {
    val rawLimit = try {
      client.getTokenLimit()
    } catch (e: GenAiException) {
      when (e.errorCode) {
        GenAiException.ErrorCode.NOT_SUPPORTED -> Int.MAX_VALUE
        in fallbackErrorCodes -> return BudgetResult.Fallback(e.errorCode)
        else -> throw translateGenerationGenAiException(e)
      }
    } catch (e: RemoteException) {
      throw LlmTransientException("Android AICore connection interrupted.", e)
    }

    if (rawLimit <= 0 || rawLimit == Int.MAX_VALUE) {
      return BudgetResult.Ready(
        BudgetedPrompt(
          text = rawPrompt.trim(),
          effectiveMaxOutputTokens = requestedMaxOutputTokens,
          budgetConfirmed = false,
        ),
      )
    }

    val effectiveMaxOutputTokens = minOf(requestedMaxOutputTokens, (rawLimit / 2).coerceAtLeast(1))
    val inputBudget = (rawLimit - effectiveMaxOutputTokens).coerceAtLeast(MIN_INPUT_TOKENS)
    var candidate = truncateSurrogateSafe(rawPrompt.trim(), inputBudget * APPROX_CHARS_PER_TOKEN)
    var budgetConfirmed = false
    var checking = true
    while (checking && candidate.length > MIN_TRUNCATED_CHARS) {
      val countResult = countTokensOrNull(
        client = client,
        prompt = candidate,
        maxOutputTokens = effectiveMaxOutputTokens,
        countTokensFn = countTokensFn,
        fallbackErrorCodes = fallbackErrorCodes,
      )
      when (countResult) {
        TokenCountResult.Unsupported -> checking = false
        is TokenCountResult.Fallback -> return BudgetResult.Fallback(countResult.errorCode)
        is TokenCountResult.Count -> {
          if (countResult.total <= inputBudget) {
            budgetConfirmed = true
            checking = false
          } else {
            candidate = truncateSurrogateSafe(candidate, (candidate.length * 3) / 4)
          }
        }
      }
    }
    return BudgetResult.Ready(
      BudgetedPrompt(
        text = candidate,
        effectiveMaxOutputTokens = effectiveMaxOutputTokens,
        budgetConfirmed = budgetConfirmed,
      ),
    )
  }

  private sealed interface TokenCountResult {
    data class Count(val total: Int) : TokenCountResult
    data object Unsupported : TokenCountResult
    data class Fallback(val errorCode: Int) : TokenCountResult
  }

  private suspend fun countTokensOrNull(
    client: PromptModelClient,
    prompt: String,
    maxOutputTokens: Int,
    countTokensFn: suspend (PromptModelClient, String, Int) -> Int,
    fallbackErrorCodes: Set<Int>,
  ): TokenCountResult = try {
    TokenCountResult.Count(countTokensFn(client, prompt, maxOutputTokens))
  } catch (ce: CancellationException) {
    throw ce
  } catch (e: GenAiException) {
    when (e.errorCode) {
      GenAiException.ErrorCode.NOT_SUPPORTED -> TokenCountResult.Unsupported
      in fallbackErrorCodes -> TokenCountResult.Fallback(e.errorCode)
      else -> throw translateGenerationGenAiException(e)
    }
  } catch (e: RemoteException) {
    throw LlmTransientException("Android AICore connection interrupted.", e)
  }

  private suspend fun readBaseModelNameOrNull(client: PromptModelClient): String? = try {
    client.getBaseModelName().takeIf { it.isNotBlank() }
  } catch (ce: CancellationException) {
    throw ce
  } catch (e: GenAiException) {
    if (e.errorCode == GenAiException.ErrorCode.NOT_SUPPORTED) {
      null
    } else {
      logcat(LogPriority.WARN, tag = LOG_TAG) { "Could not read Gemini Nano base model name (code=${e.errorCode})" }
      null
    }
  } catch (_: RemoteException) {
    null
  }

  private fun mapProbeGenAiException(e: GenAiException): LlmAvailability = when {
    isPermanentErrorCode(e.errorCode) -> LlmAvailability.Unavailable(UNAVAILABLE_REASON)
    e.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
      LlmAvailability.Error("On-device AI quota temporarily exceeded.")
    e.errorCode == GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE ->
      LlmAvailability.Error("Not enough free storage to prepare Gemini Nano.")
    e.errorCode == GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED ->
      LlmAvailability.Error("Keep the app open to check Gemini Nano status.")
    else -> {
      logcat(LogPriority.WARN, tag = LOG_TAG) {
        "Gemini Nano probe GenAiException (errorCode=${e.errorCode}): ${e.asLog()}"
      }
      LlmAvailability.Error(e.message?.takeIf { it.isNotBlank() } ?: "On-device AI status unavailable.")
    }
  }

  private fun mapAcquireGenAiException(e: GenAiException): AcquireOutcome = when {
    isPermanentErrorCode(e.errorCode) -> AcquireOutcome.Unavailable
    e.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
      AcquireOutcome.QuotaExceeded(toQuotaException(e))
    e.errorCode == GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED ->
      AcquireOutcome.BackgroundBlocked(LlmBackgroundBlockedException(BACKGROUND_BLOCKED_MESSAGE, e))
    else -> AcquireOutcome.TransientError(e)
  }

  private fun translateGenerationGenAiException(e: GenAiException): RuntimeException = when (e.errorCode) {
    GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> toQuotaException(e)
    GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> LlmBackgroundBlockedException(BACKGROUND_BLOCKED_MESSAGE, e)
    else -> LlmTransientException(e.message?.takeIf { it.isNotBlank() } ?: "On-device AI generation failed.", e)
  }

  private fun toQuotaException(e: GenAiException): LlmQuotaExceededException {
    val retryMs = extractRetryDelayMillis(e) ?: DEFAULT_QUOTA_RETRY_MS
    logcat(LogPriority.WARN, tag = LOG_TAG) {
      "Gemini Nano quota exceeded (PER_APP_BATTERY_USE_QUOTA_EXCEEDED), retryMs=$retryMs"
    }
    return LlmQuotaExceededException(
      message = "Gemini Nano quota exceeded (retry in ${retryMs}ms).",
      retryDelayMillis = retryMs,
      cause = e,
    )
  }

  private fun isPermanentErrorCode(errorCode: Int): Boolean =
    errorCode == GenAiException.ErrorCode.NOT_SUPPORTED ||
      errorCode == GenAiException.ErrorCode.NOT_AVAILABLE ||
      errorCode == GenAiException.ErrorCode.FEATURE_NOT_FOUND ||
      errorCode == GenAiException.ErrorCode.AICORE_INCOMPATIBLE ||
      errorCode == GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE

  private fun extractRetryDelayMillis(exception: GenAiException): Long? {
    val delayDuration = runCatching { exception.retryDelay }.getOrNull() ?: return null
    val millis = delayDuration.toMillis()
    return millis.takeIf { it > 0L }
  }

  private fun canShrinkAfterOverflow(
    budgetConfirmed: Boolean,
    candidateLength: Int,
    overflowAttempts: Int,
  ): Boolean = !budgetConfirmed &&
    candidateLength > MIN_TRUNCATED_CHARS &&
    overflowAttempts < MAX_OVERFLOW_RETRIES

  private fun formatTransientReason(cause: Throwable?): String = when {
    cause is GenAiException && cause.errorCode == GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE ->
      "Not enough free storage to prepare Gemini Nano."
    else -> "Gemini Nano is temporarily unavailable. Try again shortly."
  }

  private data class BudgetedPrompt(val text: String, val effectiveMaxOutputTokens: Int, val budgetConfirmed: Boolean)

  internal companion object {
    const val DEFAULT_MODEL_DISPLAY_NAME = "Gemini Nano"
    const val UNAVAILABLE_REASON =
      "Gemini Nano via Android AICore is not supported on this device. " +
        "Keyword search, OCR, and collections still run on-device."
    private const val BACKGROUND_BLOCKED_MESSAGE = "Gemini Nano can only run while the app is open."
    private const val APPROX_CHARS_PER_TOKEN = 4
    private const val MIN_INPUT_TOKENS = 64
    private const val MIN_TRUNCATED_CHARS = 32
    private const val MAX_BUSY_RETRIES = 3
    private const val MAX_OVERFLOW_RETRIES = 4
    private const val BASE_BUSY_DELAY_MS = 500L
    private const val DEFAULT_QUOTA_RETRY_MS = 3_600_000L
    private val STRUCTURED_FALLBACK_ERROR_CODES = setOf(
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_REQUEST_ERROR,
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_RESPONSE_ERROR,
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR,
      GenAiException.ErrorCode.FEATURE_NOT_FOUND,
    )

    fun formatDisplayModelName(rawName: String?): String {
      val cleaned = rawName?.trim().orEmpty()
      if (cleaned.isEmpty()) return DEFAULT_MODEL_DISPLAY_NAME
      return if (cleaned.contains("gemini", ignoreCase = true)) {
        cleaned
      } else {
        "$DEFAULT_MODEL_DISPLAY_NAME ($cleaned)"
      }
    }
  }
}

internal fun truncateSurrogateSafe(text: String, maxChars: Int): String {
  if (maxChars <= 0) return ""
  if (text.length <= maxChars) return text
  var end = maxChars
  if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
    end -= 1
  }
  return text.substring(0, end).trimEnd()
}

@Suppress("TooGenericExceptionCaught")
private fun AutoCloseable.closeQuietly() {
  try {
    close()
  } catch (_: Throwable) {
    // Best-effort resource cleanup.
  }
}
