package dev.bongballe.data.llm

import android.os.RemoteException
import com.google.common.truth.Truth.assertThat
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import dev.bongballe.libs.model.LlmAvailability
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MlKitGenAiPromptLlmEngineTest {

  @Test
  fun checkAvailability_probesWithoutDownloadingOrWarmingUpAndClosesProbe(): Unit = runBlocking {
    val availableClient = FakePromptModelClient(status = FeatureStatus.AVAILABLE, baseModelName = "nano-v3")
    val availableEngine = MlKitGenAiPromptLlmEngine(clientFactory = { availableClient })
    assertThat(availableEngine.checkAvailability()).isEqualTo(LlmAvailability.Ready("Gemini Nano (nano-v3)"))
    assertThat(availableClient.downloadCount).isEqualTo(0)
    assertThat(availableClient.warmupCount).isEqualTo(0)
    assertThat(availableClient.closed).isTrue()

    val downloadableClient = FakePromptModelClient(status = FeatureStatus.DOWNLOADABLE)
    val downloadableEngine = MlKitGenAiPromptLlmEngine(clientFactory = { downloadableClient })
    assertThat(downloadableEngine.checkAvailability()).isEqualTo(LlmAvailability.Downloadable)
    assertThat(downloadableClient.downloadCount).isEqualTo(0)
    assertThat(downloadableClient.closed).isTrue()

    val downloadingClient = FakePromptModelClient(status = FeatureStatus.DOWNLOADING)
    val downloadingEngine = MlKitGenAiPromptLlmEngine(clientFactory = { downloadingClient })
    assertThat(downloadingEngine.checkAvailability()).isEqualTo(LlmAvailability.Downloading)
    assertThat(downloadingClient.closed).isTrue()

    val unavailableClient = FakePromptModelClient(status = FeatureStatus.UNAVAILABLE)
    val unavailableEngine = MlKitGenAiPromptLlmEngine(clientFactory = { unavailableClient })
    assertThat(unavailableEngine.checkAvailability()).isInstanceOf(LlmAvailability.Unavailable::class.java)
    assertThat(unavailableClient.closed).isTrue()

    val permErrorClient = FakePromptModelClient(
      onCheckStatus = { throw GenAiException("Incompatible", null, GenAiException.ErrorCode.AICORE_INCOMPATIBLE) },
    )
    val permErrorEngine = MlKitGenAiPromptLlmEngine(clientFactory = { permErrorClient })
    assertThat(permErrorEngine.checkAvailability()).isInstanceOf(LlmAvailability.Unavailable::class.java)
    assertThat(permErrorClient.closed).isTrue()

    val diskErrorClient = FakePromptModelClient(
      onCheckStatus = { throw GenAiException("Full", null, GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE) },
    )
    val diskErrorEngine = MlKitGenAiPromptLlmEngine(clientFactory = { diskErrorClient })
    val diskStatus = diskErrorEngine.checkAvailability()
    assertThat(diskStatus).isInstanceOf(LlmAvailability.Error::class.java)
    assertThat((diskStatus as LlmAvailability.Error).reason).contains("storage")
    assertThat(diskErrorClient.closed).isTrue()

    val remoteErrorClient = FakePromptModelClient(onCheckStatus = { throw RemoteException("Binder dead") })
    val remoteErrorEngine = MlKitGenAiPromptLlmEngine(clientFactory = { remoteErrorClient })
    assertThat(remoteErrorEngine.checkAvailability()).isInstanceOf(LlmAvailability.Error::class.java)
    assertThat(remoteErrorClient.closed).isTrue()
  }

  @Test
  fun prepareModel_downloadsWarmsUpAndCoalescesConcurrentCalls(): Unit = runBlocking {
    val downloadStarted = CompletableDeferred<Unit>()
    val releaseDownload = CompletableDeferred<Unit>()
    var factoryCalls = 0
    val client = FakePromptModelClient(
      status = FeatureStatus.DOWNLOADABLE,
      baseModelName = "Gemini Nano v3",
      onDownload = {
        flow {
          emit(DownloadStatus.DownloadStarted(1_000L))
          downloadStarted.complete(Unit)
          releaseDownload.await()
          emit(DownloadStatus.DownloadCompleted)
        }
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(
      clientFactory = {
        factoryCalls += 1
        client
      },
    )

    val first = async { engine.prepareModel() }
    downloadStarted.await()
    assertThat(engine.checkAvailability()).isEqualTo(LlmAvailability.Downloading)
    val second = async { engine.prepareModel() }
    releaseDownload.complete(Unit)

    assertThat(first.await()).isEqualTo(LlmAvailability.Ready("Gemini Nano v3"))
    assertThat(second.await()).isEqualTo(LlmAvailability.Ready("Gemini Nano v3"))
    assertThat(factoryCalls).isEqualTo(1)
    assertThat(client.downloadCount).isEqualTo(1)
    assertThat(client.warmupCount).isEqualTo(1)

    engine.close()
    assertThat(client.closed).isTrue()
  }

  @Test
  fun generate_retriesBusyAndHonorsRetryDelayAndShrinksOnTokenBudget(): Unit = runBlocking {
    val recordedDelays = mutableListOf<Long>()
    val recordedPrompts = mutableListOf<String>()
    var attempts = 0
    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      tokenLimit = 200,
      onCountTokens = { prompt -> prompt.length },
      onGenerate = { prompt, _ ->
        recordedPrompts.add(prompt)
        attempts += 1
        if (attempts == 1) {
          throw GenAiException("Busy", null, GenAiException.ErrorCode.BUSY, Duration.ofMillis(250))
        }
        "Compact answer"
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(
      sleep = { ms -> recordedDelays.add(ms) },
      clientFactory = { client },
    )

    val result = engine.generate("A".repeat(400), maxOutputTokens = 100)
    assertThat(result).isEqualTo("Compact answer")
    assertThat(recordedDelays).containsExactly(250L)
    assertThat(recordedPrompts).hasSize(2)
    assertThat(recordedPrompts.first().length).isAtMost(100)
    engine.close()
  }

  @Test
  fun generate_shrinksOnRequestTooLargeWhenTokenCountUnsupported(): Unit = runBlocking {
    val lengths = mutableListOf<Int>()
    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      tokenLimit = Int.MAX_VALUE,
      onGenerate = { prompt, _ ->
        lengths.add(prompt.length)
        if (lengths.size == 1) {
          throw GenAiException("Too large", null, GenAiException.ErrorCode.REQUEST_TOO_LARGE)
        }
        "Recovered"
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })

    val result = engine.generate("B".repeat(200), maxOutputTokens = 64)
    assertThat(result).isEqualTo("Recovered")
    assertThat(lengths).hasSize(2)
    assertThat(lengths[1]).isLessThan(lengths[0])
    engine.close()
  }

  @Test
  fun generate_mapsQuotaExceededAndBackgroundBlockedExceptions(): Unit = runBlocking {
    val quotaClient = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      onGenerate = { _, _ ->
        throw GenAiException(
          "Quota",
          null,
          GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
          Duration.ofMinutes(20),
        )
      },
    )
    val quotaEngine = MlKitGenAiPromptLlmEngine(clientFactory = { quotaClient })
    val quotaError = assertThrows(LlmQuotaExceededException::class.java) {
      runBlocking { quotaEngine.generate("Hello") }
    }
    assertThat(quotaError.retryDelayMillis).isEqualTo(Duration.ofMinutes(20).toMillis())
    quotaEngine.close()

    val bgClient = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      onGenerate = { _, _ ->
        throw GenAiException("Blocked", null, GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED)
      },
    )
    val bgEngine = MlKitGenAiPromptLlmEngine(clientFactory = { bgClient })
    assertThrows(LlmBackgroundBlockedException::class.java) {
      runBlocking { bgEngine.generate("Hello") }
    }
    bgEngine.close()
  }

  @Test
  fun generate_doesNotDownloadOnNonBlockingCallAndUsesInjectedIoContext(): Unit = runBlocking {
    val callerThread = Thread.currentThread().name
    var executionThread: String? = null
    val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "test-prompt-io-thread") }
    try {
      val notReadyClient = FakePromptModelClient(status = FeatureStatus.DOWNLOADABLE)
      val notReadyEngine = MlKitGenAiPromptLlmEngine(
        ioContext = ioExecutor.asCoroutineDispatcher(),
        clientFactory = {
          executionThread = Thread.currentThread().name
          notReadyClient
        },
      )
      assertThrows(LlmTransientException::class.java) {
        runBlocking { notReadyEngine.generate("Hi") }
      }
      assertThat(notReadyClient.downloadCount).isEqualTo(0)
      assertThat(executionThread).startsWith("test-prompt-io-thread")
      assertThat(executionThread).isNotEqualTo(callerThread)
    } finally {
      ioExecutor.shutdownNow()
    }
  }

  @Test
  fun close_isSafeWhenIdleAndCancelsInFlightGeneration(): Unit = runBlocking {
    val idleEngine = MlKitGenAiPromptLlmEngine(clientFactory = { FakePromptModelClient() })
    idleEngine.close()
    idleEngine.close()

    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      onGenerate = { _, _ ->
        started.complete(Unit)
        try {
          release.await()
          "late"
        } finally {
          withContext(NonCancellable) {}
        }
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })
    supervisorScope {
      val job = async { engine.generate("Slow prompt") }
      withTimeout(2_000L) { started.await() }
      engine.close()
      val thrown = try {
        job.await()
        null
      } catch (e: LlmTransientException) {
        e
      }
      assertThat(thrown).isInstanceOf(LlmTransientException::class.java)
    }
    assertThat(client.closed).isTrue()
    assertThat(client.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun close_waitsForAllInFlightGenerationsBeforeClosingClientOnce(): Unit = runBlocking {
    val startedCount = AtomicInteger(0)
    val firstStarted = CompletableDeferred<Unit>()
    val secondStarted = CompletableDeferred<Unit>()
    val firstGate = CompletableDeferred<Unit>()
    val secondGate = CompletableDeferred<Unit>()

    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      onGenerate = { prompt, _ ->
        val index = startedCount.incrementAndGet()
        if (index == 1) {
          firstStarted.complete(Unit)
          withContext(NonCancellable) { firstGate.await() }
        } else {
          secondStarted.complete(Unit)
          withContext(NonCancellable) { secondGate.await() }
        }
        prompt
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })
    withTimeout(5_000L) {
      supervisorScope {
        val firstJob = async { engine.generate("first") }
        firstStarted.await()
        val secondJob = async { engine.generate("second") }
        secondStarted.await()

        engine.close()
        engine.close()
        assertThat(client.closed).isFalse()

        firstGate.complete(Unit)
        val firstThrown = try {
          firstJob.await()
          null
        } catch (e: LlmTransientException) {
          e
        }
        assertThat(firstThrown).isInstanceOf(LlmTransientException::class.java)
        assertThat(client.closed).isFalse()

        secondGate.complete(Unit)
        val secondThrown = try {
          secondJob.await()
          null
        } catch (e: LlmTransientException) {
          e
        }
        assertThat(secondThrown).isInstanceOf(LlmTransientException::class.java)
      }
    }
    assertThat(client.closed).isTrue()
    assertThat(client.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun callerCancellation_propagatesCancellationWithoutClosingClient(): Unit = runBlocking {
    val started = CompletableDeferred<Unit>()
    val gate = CompletableDeferred<Unit>()
    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      onGenerate = { prompt, _ ->
        if (prompt == "cancel-me") {
          started.complete(Unit)
          gate.await()
        }
        "ok:$prompt"
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })
    try {
      withTimeout(5_000L) {
        supervisorScope {
          val job = async { engine.generate("cancel-me") }
          started.await()
          job.cancel()
          val thrown = try {
            job.await()
            null
          } catch (ce: CancellationException) {
            ce
          }
          assertThat(thrown).isNotNull()
        }
        assertThat(client.closed).isFalse()
        assertThat(engine.generate("next")).isEqualTo("ok:next")
      }
    } finally {
      engine.close()
    }
    assertThat(client.closed).isTrue()
    assertThat(client.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun close_completesSynchronouslyAcrossRepeatedConcurrentCloseRaces(): Unit = runBlocking {
    repeat(50) {
      val started = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      val client = FakePromptModelClient(
        status = FeatureStatus.AVAILABLE,
        onGenerate = { _, _ ->
          started.complete(Unit)
          try {
            release.await()
            "late"
          } finally {
            withContext(NonCancellable) {}
          }
        },
      )
      val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })
      withTimeout(5_000L) {
        supervisorScope {
          val job = async { engine.generate("Slow prompt") }
          started.await()
          engine.close()
          val thrown = try {
            job.await()
            null
          } catch (e: LlmTransientException) {
            e
          }
          assertThat(thrown).isInstanceOf(LlmTransientException::class.java)
        }
      }
      assertThat(client.closed).isTrue()
      assertThat(client.closeCount.get()).isEqualTo(1)
    }
  }

  @Test
  fun generateStructuredAsk_returnsUnsupportedWhenStructuredOutputUnsupported(): Unit = runBlocking {
    var generateStructuredCalls = 0
    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      structuredOutputSupported = false,
      onGenerateStructuredAsk = { _, _ ->
        generateStructuredCalls += 1
        null
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })

    val result = engine.generateStructuredAsk("When does lease expire?")
    assertThat(result).isEqualTo(StructuredAskResult.Unsupported)
    assertThat(generateStructuredCalls).isEqualTo(0)
    engine.close()
  }

  @Test
  fun generateStructuredAsk_usesTypedTokenBudgetAndMapsStructuredResponse(): Unit = runBlocking {
    val recordedPrompts = mutableListOf<String>()
    var typedCountCalls = 0
    val client = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      tokenLimit = 200,
      structuredOutputSupported = true,
      onCountStructuredTokens = { prompt ->
        typedCountCalls += 1
        prompt.length
      },
      onGenerateStructuredAsk = { prompt, _ ->
        recordedPrompts.add(prompt)
        GenerableAskResponse(
          answer = "Lease ends Dec 31 [1].",
          cards = listOf(
            GenerableAskCard(
              kind = "timeline",
              title = "Key dates",
              primaryText = null,
              secondaryText = null,
              tertiaryText = null,
              items = listOf(
                GenerableCardItem(label = "Dec 31, 2026", value = "Lease expires", extra = "2026-12-31"),
              ),
              citations = listOf(1),
            ),
          ),
        )
      },
    )
    val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })

    val result = engine.generateStructuredAsk("A".repeat(400), maxOutputTokens = 100)
    assertThat(typedCountCalls).isGreaterThan(0)
    assertThat(recordedPrompts.first().length).isAtMost(100)
    assertThat(result).isInstanceOf(StructuredAskResult.Success::class.java)
    val response = (result as StructuredAskResult.Success).response
    assertThat(response.answer).isEqualTo("Lease ends Dec 31 [1].")
    assertThat(response.cards).hasSize(1)
    val card = response.cards.first() as dev.bongballe.libs.model.A2uiCard.Timeline
    assertThat(card.items.first().isoDate).isEqualTo("2026-12-31")
    engine.close()
  }

  @Test
  fun generateStructuredAsk_returnsUnsupportedWhenTokenCountingHitsFallbackError(): Unit = runBlocking {
    val errorCodes = listOf(
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_REQUEST_ERROR,
      GenAiException.ErrorCode.FEATURE_NOT_FOUND,
    )
    for (code in errorCodes) {
      var generateCalls = 0
      val client = FakePromptModelClient(
        status = FeatureStatus.AVAILABLE,
        tokenLimit = 200,
        structuredOutputSupported = true,
        onCountStructuredTokens = { throw GenAiException("Unsupported", null, code) },
        onGenerateStructuredAsk = { _, _ ->
          generateCalls += 1
          null
        },
      )
      val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })
      assertThat(engine.generateStructuredAsk("Q".repeat(64))).isEqualTo(StructuredAskResult.Unsupported)
      assertThat(generateCalls).isEqualTo(0)
      engine.close()
    }
  }

  @Test
  fun generateStructuredAsk_returnsFailedOnStructuredOutputParseOrMaxTokenErrors(): Unit = runBlocking {
    val errorCodes = listOf(
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_REQUEST_ERROR,
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_RESPONSE_ERROR,
      GenAiException.ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR,
      GenAiException.ErrorCode.FEATURE_NOT_FOUND,
    )
    for (code in errorCodes) {
      val client = FakePromptModelClient(
        status = FeatureStatus.AVAILABLE,
        structuredOutputSupported = true,
        onGenerateStructuredAsk = { _, _ ->
          throw GenAiException("Structured failed", null, code)
        },
      )
      val engine = MlKitGenAiPromptLlmEngine(clientFactory = { client })
      assertThat(engine.generateStructuredAsk("Question?")).isEqualTo(StructuredAskResult.Failed)
      engine.close()
    }
  }

  @Test
  fun generateStructuredAsk_propagatesQuotaAndBackgroundExceptions(): Unit = runBlocking {
    val quotaClient = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      structuredOutputSupported = true,
      onGenerateStructuredAsk = { _, _ ->
        throw GenAiException(
          "Quota",
          null,
          GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
          Duration.ofMinutes(10),
        )
      },
    )
    val quotaEngine = MlKitGenAiPromptLlmEngine(clientFactory = { quotaClient })
    assertThrows(LlmQuotaExceededException::class.java) {
      runBlocking { quotaEngine.generateStructuredAsk("Hello") }
    }
    quotaEngine.close()

    val bgClient = FakePromptModelClient(
      status = FeatureStatus.AVAILABLE,
      structuredOutputSupported = true,
      onGenerateStructuredAsk = { _, _ ->
        throw GenAiException("Blocked", null, GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED)
      },
    )
    val bgEngine = MlKitGenAiPromptLlmEngine(clientFactory = { bgClient })
    assertThrows(LlmBackgroundBlockedException::class.java) {
      runBlocking { bgEngine.generateStructuredAsk("Hello") }
    }
    bgEngine.close()
  }

  private class FakePromptModelClient(
    private val status: Int = FeatureStatus.AVAILABLE,
    private val baseModelName: String = "nano-v3",
    private val tokenLimit: Int = 4_000,
    private val structuredOutputSupported: Boolean = false,
    private val onCheckStatus: suspend () -> Int = { status },
    private val onDownload: () -> Flow<DownloadStatus> = { emptyFlow() },
    private val onCountTokens: suspend (String) -> Int = { it.length / 4 },
    private val onCountStructuredTokens: suspend (String) -> Int = { onCountTokens(it) },
    private val onGenerate: suspend (String, Int) -> String = { _, _ -> "ok" },
    private val onGenerateStructuredAsk: suspend (String, Int) -> GenerableAskResponse? = { _, _ -> null },
  ) : PromptModelClient {
    var downloadCount = 0
    var warmupCount = 0

    @Volatile
    var closed = false
    val closeCount = AtomicInteger(0)

    override suspend fun checkStatus(): Int = onCheckStatus()

    override fun download(): Flow<DownloadStatus> {
      downloadCount += 1
      return onDownload()
    }

    override suspend fun warmup() {
      warmupCount += 1
    }

    override suspend fun getBaseModelName(): String = baseModelName

    override suspend fun getTokenLimit(): Int = tokenLimit

    override suspend fun countTokens(prompt: String, maxOutputTokens: Int): Int = onCountTokens(prompt)

    override suspend fun isStructuredOutputSupported(): Boolean = structuredOutputSupported

    override suspend fun countStructuredAskTokens(prompt: String, maxOutputTokens: Int): Int =
      onCountStructuredTokens(prompt)

    override suspend fun generateContent(prompt: String, maxOutputTokens: Int): String =
      onGenerate(prompt, maxOutputTokens)

    override suspend fun generateStructuredAsk(prompt: String, maxOutputTokens: Int): GenerableAskResponse? =
      onGenerateStructuredAsk(prompt, maxOutputTokens)

    override fun close() {
      closed = true
      closeCount.incrementAndGet()
    }
  }
}
