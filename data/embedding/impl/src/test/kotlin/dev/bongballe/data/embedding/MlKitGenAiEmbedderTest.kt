package dev.bongballe.data.embedding

import com.google.common.truth.Truth.assertThat
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.embedding.CountTokensResponse
import com.google.mlkit.genai.embedding.EmbeddingMetadata
import com.google.mlkit.genai.embedding.EmbeddingModel
import com.google.mlkit.genai.embedding.EmbeddingRequest
import com.google.mlkit.genai.embedding.EmbeddingResult
import com.google.mlkit.genai.embedding.EmbeddingVector
import java.time.Duration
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
import kotlinx.coroutines.yield
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MlKitGenAiEmbedderTest {

  @Test
  fun resolveDescriptor_returnsUnavailableWhenNoModelsAndDoesNotStickyCache(): Unit = runBlocking {
    var available = false
    val readyModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256, 768),
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { if (available) listOf(readyModel) else emptyList() },
    )

    assertThat(embedder.resolveDescriptor()).isEqualTo(EmbedderResolution.Unavailable)

    available = true
    val resolution = embedder.resolveDescriptor()
    assertThat(resolution).isEqualTo(
      EmbedderResolution.Ready(EmbedderDescriptor(modelSignature = "embedding_gemma_v2", dimension = 256)),
    )
    assertThat(readyModel.warmupCount).isEqualTo(1)
    embedder.close()
    assertThat(readyModel.closed).isTrue()
  }

  @Test
  fun resolveDescriptor_returnsUnavailableAndClosesModelWhenDimensionMismatches(): Unit = runBlocking {
    val wrongDimModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(768),
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(wrongDimModel) },
    )

    assertThat(embedder.resolveDescriptor()).isEqualTo(EmbedderResolution.Unavailable)
    assertThat(wrongDimModel.closed).isTrue()
  }

  @Test
  fun resolveDescriptor_propagatesQuotaExceededException() {
    val quotaModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onWarmup = {
        throw GenAiException(
          "Quota exceeded",
          null,
          GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
          Duration.ofMinutes(15),
        )
      },
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(quotaModel) },
    )

    val thrown = assertThrows(EmbeddingQuotaExceededException::class.java) {
      runBlocking { embedder.resolveDescriptor() }
    }
    assertThat(thrown.retryDelayMillis).isEqualTo(Duration.ofMinutes(15).toMillis())
    assertThat(quotaModel.closed).isTrue()
  }

  @Test
  fun resolveDescriptor_distinguishesTransientErrorsFromPermanentIncompatibility(): Unit = runBlocking {
    var shouldFail = true
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = {
        if (shouldFail) throw android.os.RemoteException("AICore temporarily offline")
        listOf(model)
      },
    )

    assertThat(embedder.resolveDescriptor()).isInstanceOf(EmbedderResolution.TransientError::class.java)

    shouldFail = false
    assertThat(embedder.resolveDescriptor()).isEqualTo(
      EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)),
    )
    embedder.close()

    val busyModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onWarmup = { throw GenAiException("Busy", null, GenAiException.ErrorCode.BUSY, Duration.ZERO) },
    )
    val busyEmbedder = MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(busyModel) })
    assertThat(busyEmbedder.resolveDescriptor()).isInstanceOf(EmbedderResolution.TransientError::class.java)

    val unsupportedModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onWarmup = { throw GenAiException("Unsupported", null, GenAiException.ErrorCode.NOT_SUPPORTED, Duration.ZERO) },
    )
    val unsupportedEmbedder = MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(unsupportedModel) })
    assertThat(unsupportedEmbedder.resolveDescriptor()).isEqualTo(EmbedderResolution.Unavailable)
  }

  @Test
  fun resolveDescriptor_skipsDownloadWhenAllowDownloadIsFalse(): Unit = runBlocking {
    val downloadableModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADABLE,
    )
    val embedder = MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(downloadableModel) })

    assertThat(embedder.resolveDescriptor(allowDownload = false))
      .isInstanceOf(EmbedderResolution.TransientError::class.java)
    assertThat(downloadableModel.downloadCount).isEqualTo(0)

    assertThat(embedder.resolveDescriptor(allowDownload = true))
      .isEqualTo(EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)))
    assertThat(downloadableModel.downloadCount).isEqualTo(1)
    embedder.close()
  }

  @Test
  fun close_isIdempotentWhenNoModelLoaded() {
    val embedder = MlKitGenAiEmbedder(modelsProvider = { emptyList() })
    embedder.close()
    embedder.close()
  }

  @Test
  fun resolveDescriptor_allowDownloadFalseDoesNotBlockBehindInFlightDownload(): Unit = runBlocking {
    val downloadStarted = CompletableDeferred<Unit>()
    val downloadGate = CompletableDeferred<Unit>()
    val downloadableModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADABLE,
      downloadFlow = flow {
        downloadStarted.complete(Unit)
        downloadGate.await()
      },
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(downloadableModel) },
    )
    try {
      withTimeout(5_000L) {
        val downloadJob = async {
          embedder.resolveDescriptor(allowDownload = true)
        }
        downloadStarted.await()

        val interactiveResult = embedder.resolveDescriptor(allowDownload = false)
        assertThat(interactiveResult).isInstanceOf(EmbedderResolution.TransientError::class.java)
        assertThat(downloadJob.isActive).isTrue()

        downloadGate.complete(Unit)
        assertThat(downloadJob.await())
          .isEqualTo(EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)))
        assertThat(downloadableModel.downloadCount).isEqualTo(1)
      }
    } finally {
      embedder.close()
    }
  }

  @Test
  fun resolveDescriptor_deduplicatesConcurrentAllowDownloadTrue(): Unit = runBlocking {
    val downloadStarted = CompletableDeferred<Unit>()
    val downloadGate = CompletableDeferred<Unit>()
    val downloadableModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADABLE,
      downloadFlow = flow {
        downloadStarted.complete(Unit)
        downloadGate.await()
      },
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(downloadableModel) },
    )
    try {
      withTimeout(5_000L) {
        val first = async { embedder.resolveDescriptor(allowDownload = true) }
        downloadStarted.await()
        val second = async { embedder.resolveDescriptor(allowDownload = true) }
        yield()

        downloadGate.complete(Unit)
        val expected = EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256))
        assertThat(first.await()).isEqualTo(expected)
        assertThat(second.await()).isEqualTo(expected)
        assertThat(downloadableModel.downloadCount).isEqualTo(1)
        assertThat(downloadableModel.warmupCount).isEqualTo(1)
      }
    } finally {
      embedder.close()
    }
  }

  @Test
  fun close_waitsForAllInFlightEmbeddingsBeforeClosingModelOnce(): Unit = runBlocking {
    val startedCount = AtomicInteger(0)
    val firstStarted = CompletableDeferred<Unit>()
    val secondStarted = CompletableDeferred<Unit>()
    val firstGate = CompletableDeferred<Unit>()
    val secondGate = CompletableDeferred<Unit>()
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGenerateEmbedding = {
        val index = startedCount.incrementAndGet()
        if (index == 1) {
          firstStarted.complete(Unit)
          withContext(NonCancellable) { firstGate.await() }
        } else {
          secondStarted.complete(Unit)
          withContext(NonCancellable) { secondGate.await() }
        }
      },
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(model) },
    )
    withTimeout(5_000L) {
      supervisorScope {
        val firstJob = async { embedder.embed("first", EmbeddingTask.RETRIEVAL_QUERY) }
        firstStarted.await()
        val secondJob = async { embedder.embed("second", EmbeddingTask.RETRIEVAL_QUERY) }
        secondStarted.await()

        embedder.close()
        embedder.close()
        assertThat(model.closed).isFalse()

        firstGate.complete(Unit)
        val firstThrown = try {
          firstJob.await()
          null
        } catch (e: EmbedderTransientException) {
          e
        }
        assertThat(firstThrown).isInstanceOf(EmbedderTransientException::class.java)
        assertThat(model.closed).isFalse()

        secondGate.complete(Unit)
        val secondThrown = try {
          secondJob.await()
          null
        } catch (e: EmbedderTransientException) {
          e
        }
        assertThat(secondThrown).isInstanceOf(EmbedderTransientException::class.java)
      }
    }
    assertThat(model.closed).isTrue()
    assertThat(model.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun callerCancellation_propagatesCancellationWithoutClosingModel(): Unit = runBlocking {
    val calls = AtomicInteger(0)
    val started = CompletableDeferred<Unit>()
    val gate = CompletableDeferred<Unit>()
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGenerateEmbedding = {
        if (calls.incrementAndGet() == 1) {
          started.complete(Unit)
          gate.await()
        }
      },
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(model) },
    )
    try {
      withTimeout(5_000L) {
        supervisorScope {
          val job = async { embedder.embed("cancel me", EmbeddingTask.RETRIEVAL_QUERY) }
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
        assertThat(model.closed).isFalse()
        assertThat(embedder.embed("next", EmbeddingTask.RETRIEVAL_QUERY)).hasLength(256)
      }
    } finally {
      embedder.close()
    }
    assertThat(model.closed).isTrue()
    assertThat(model.closeCount.get()).isEqualTo(1)
  }

  @Test
  fun resolveDescriptor_runsOnInjectedIoContext(): Unit = runBlocking {
    val callerThread = Thread.currentThread().name
    var providerThread: String? = null
    val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "test-embed-io-thread")
    }
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
    )
    try {
      val embedder = MlKitGenAiEmbedder(
        targetDimension = 256,
        ioContext = ioExecutor.asCoroutineDispatcher(),
        modelsProvider = {
          providerThread = Thread.currentThread().name
          listOf(model)
        },
      )
      assertThat(embedder.resolveDescriptor())
        .isEqualTo(EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)))
      assertThat(providerThread).startsWith("test-embed-io-thread")
      assertThat(providerThread).isNotEqualTo(callerThread)
      embedder.close()
    } finally {
      ioExecutor.shutdownNow()
    }
  }

  @Test
  fun checkStatus_returnsReadyWithoutWarmupOrDownload(): Unit = runBlocking {
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256, 768),
      status = FeatureStatus.AVAILABLE,
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(model) },
    )

    assertThat(embedder.checkStatus()).isEqualTo(
      EmbedderStatus.Ready(EmbedderDescriptor(modelSignature = "embedding_gemma_v2", dimension = 256)),
    )
    assertThat(model.warmupCount).isEqualTo(0)
    assertThat(model.downloadCount).isEqualTo(0)
    assertThat(model.closed).isTrue()
  }

  @Test
  fun checkStatus_returnsUnavailableWhenMetadataDimensionMismatches(): Unit = runBlocking {
    val wrongDimModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(768),
      status = FeatureStatus.AVAILABLE,
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(wrongDimModel) },
    )

    assertThat(embedder.checkStatus()).isEqualTo(EmbedderStatus.Unavailable)
    assertThat(wrongDimModel.warmupCount).isEqualTo(0)
    assertThat(wrongDimModel.closed).isTrue()
  }

  @Test
  fun checkStatus_distinguishesDownloadPendingDownloadingQuotaAndTransientError(): Unit = runBlocking {
    val downloadable = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADABLE,
    )
    assertThat(
      MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(downloadable) }).checkStatus(),
    ).isEqualTo(EmbedderStatus.DownloadPending)
    assertThat(downloadable.downloadCount).isEqualTo(0)
    assertThat(downloadable.closed).isTrue()

    val downloading = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADING,
    )
    assertThat(
      MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(downloading) }).checkStatus(),
    ).isEqualTo(EmbedderStatus.Downloading)
    assertThat(downloading.closed).isTrue()

    val unavailable = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.UNAVAILABLE,
    )
    assertThat(
      MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(unavailable) }).checkStatus(),
    ).isEqualTo(EmbedderStatus.Unavailable)
    assertThat(unavailable.closed).isTrue()

    val busyEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = {
        throw GenAiException("Busy", null, GenAiException.ErrorCode.BUSY, Duration.ZERO)
      },
    )
    assertThat(busyEmbedder.checkStatus()).isInstanceOf(EmbedderStatus.TransientError::class.java)

    val quotaEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = {
        throw GenAiException(
          "Quota exceeded",
          null,
          GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
          Duration.ofMinutes(10),
        )
      },
    )
    assertThat(quotaEmbedder.checkStatus()).isEqualTo(EmbedderStatus.QuotaExceeded)

    val unsupportedEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = {
        throw GenAiException("Unsupported", null, GenAiException.ErrorCode.NOT_SUPPORTED, Duration.ZERO)
      },
    )
    assertThat(unsupportedEmbedder.checkStatus()).isEqualTo(EmbedderStatus.Unavailable)

    val downloadStarted = CompletableDeferred<Unit>()
    val downloadGate = CompletableDeferred<Unit>()
    val activeDownloadModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADABLE,
      downloadFlow = flow {
        downloadStarted.complete(Unit)
        downloadGate.await()
      },
    )
    val activeEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(activeDownloadModel) },
    )
    try {
      withTimeout(5_000L) {
        val downloadJob = async { activeEmbedder.resolveDescriptor(allowDownload = true) }
        downloadStarted.await()

        assertThat(activeEmbedder.checkStatus()).isEqualTo(EmbedderStatus.Downloading)
        downloadGate.complete(Unit)
        downloadJob.await()
      }
    } finally {
      activeEmbedder.close()
    }
  }

  @Test
  fun embed_retriesBusyAndThrowsTransientOnExhaustion(): Unit = runBlocking {
    val delays = mutableListOf<Long>()
    var attempts = 0
    val busyRetryModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256, 768),
      onGenerateWithRequest = { request ->
        attempts += 1
        assertThat(request.outputDimension).isEqualTo(256)
        if (attempts == 1) {
          throw GenAiException("Busy", null, GenAiException.ErrorCode.BUSY, Duration.ofMillis(125))
        }
        EmbeddingResult(EmbeddingVector(FloatArray(256).apply { this[0] = 3f }), "embedding_gemma_v2")
      },
    )
    val retryEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      sleep = { delays.add(it) },
      modelsProvider = { listOf(busyRetryModel) },
    )
    val vector = retryEmbedder.embed("lease renewal", EmbeddingTask.RETRIEVAL_DOCUMENT, title = "Lease")
    assertThat(vector).hasLength(256)
    assertThat(vector[0]).isWithin(1e-4f).of(1f)
    assertThat(delays).containsExactly(125L)
    retryEmbedder.close()

    var exhaustedAttempts = 0
    val alwaysBusyModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGenerateWithRequest = {
        exhaustedAttempts += 1
        throw GenAiException("Always busy", null, GenAiException.ErrorCode.BUSY, Duration.ofMillis(10))
      },
    )
    val exhaustedEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      sleep = {},
      modelsProvider = { listOf(alwaysBusyModel) },
    )
    assertThrows(EmbedderTransientException::class.java) {
      runBlocking { exhaustedEmbedder.embed("doc", EmbeddingTask.RETRIEVAL_QUERY) }
    }
    assertThat(exhaustedAttempts).isEqualTo(4)
    exhaustedEmbedder.close()
  }

  @Test
  fun embed_shrinksOnRequestTooLargeAndPropagatesQuotaRetryDelay(): Unit = runBlocking {
    val lengths = mutableListOf<Int>()
    val overflowModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      tokenLimit = Int.MAX_VALUE,
      onGenerateWithRequest = { request ->
        val text = (request.content.parts.first() as com.google.mlkit.genai.embedding.TextPart).textString
        lengths.add(text.length)
        if (lengths.size == 1) {
          throw GenAiException("Too large", null, GenAiException.ErrorCode.REQUEST_TOO_LARGE)
        }
        EmbeddingResult(EmbeddingVector(FloatArray(256).apply { this[0] = 1f }), "embedding_gemma_v2")
      },
    )
    val overflowEmbedder = MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(overflowModel) })
    assertThat(overflowEmbedder.embed("A".repeat(200), EmbeddingTask.RETRIEVAL_DOCUMENT)).hasLength(256)
    assertThat(lengths).hasSize(2)
    assertThat(lengths[1]).isLessThan(lengths[0])
    overflowEmbedder.close()

    val quotaModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGenerateWithRequest = {
        throw GenAiException(
          "Quota",
          null,
          GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
          Duration.ofMinutes(12),
        )
      },
    )
    val quotaEmbedder = MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(quotaModel) })
    val quota = assertThrows(EmbeddingQuotaExceededException::class.java) {
      runBlocking { quotaEmbedder.embed("hello", EmbeddingTask.RETRIEVAL_QUERY) }
    }
    assertThat(quota.retryDelayMillis).isEqualTo(Duration.ofMinutes(12).toMillis())
    quotaEmbedder.close()
  }

  @Test
  fun resolveDescriptor_handlesDownloadFailedAndFiltersDeprecatedModels(): Unit = runBlocking {
    val failedDownloadModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      status = FeatureStatus.DOWNLOADABLE,
      downloadFlow = flow {
        emit(
          DownloadStatus.DownloadFailed(
            GenAiException("Disk full", null, GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE),
          ),
        )
      },
    )
    val failEmbedder = MlKitGenAiEmbedder(targetDimension = 256, modelsProvider = { listOf(failedDownloadModel) })
    assertThat(failEmbedder.resolveDescriptor(allowDownload = true))
      .isInstanceOf(EmbedderResolution.TransientError::class.java)
    assertThat(failedDownloadModel.warmupCount).isEqualTo(0)
    assertThat(failedDownloadModel.closed).isTrue()

    val deprecatedV2 = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      deprecated = true,
    )
    val activeV1 = FakeEmbeddingModel(
      signature = "embedding_gemma_v1",
      supportedOutputDimensions = listOf(256),
      deprecated = false,
    )
    val depEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(deprecatedV2, activeV1) },
    )
    val resolved = depEmbedder.resolveDescriptor(allowDownload = true)
    assertThat(resolved).isEqualTo(EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v1", 256)))
    assertThat(deprecatedV2.closed).isTrue()
    assertThat(deprecatedV2.signatureReadCount.get()).isEqualTo(0)
    assertThat(activeV1.closed).isFalse()
    depEmbedder.close()
  }

  @Test
  fun embed_evictsStaleHandleOnRemoteException(): Unit = runBlocking {
    val first = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGenerateWithRequest = { throw android.os.RemoteException("Binder died") },
    )
    val second = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
    )
    var calls = 0
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = {
        calls += 1
        listOf(if (calls == 1) first else second)
      },
    )

    assertThrows(EmbedderTransientException::class.java) {
      runBlocking { embedder.embed("first", EmbeddingTask.RETRIEVAL_QUERY) }
    }
    assertThat(first.closed).isTrue()

    assertThat(embedder.embed("second", EmbeddingTask.RETRIEVAL_QUERY)).hasLength(256)
    assertThat(calls).isEqualTo(2)
    embedder.close()
    assertThat(second.closed).isTrue()
  }

  @Test
  fun resolveDescriptor_closesAllCandidateModelsWhenSelectionThrows(): Unit = runBlocking {
    val first = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGetModelSignature = { throw android.os.RemoteException("IPC failed during signature read") },
    )
    val second = FakeEmbeddingModel(
      signature = "embedding_gemma_v1",
      supportedOutputDimensions = listOf(256),
    )
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(first, second) },
    )

    val result = embedder.resolveDescriptor(allowDownload = true)
    assertThat(result).isInstanceOf(EmbedderResolution.TransientError::class.java)
    assertThat(first.closed).isTrue()
    assertThat(second.closed).isTrue()

    val unexpectedFirst = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onIsDeprecated = { throw IllegalStateException("Unexpected bug during selection") },
    )
    val unexpectedSecond = FakeEmbeddingModel(
      signature = "embedding_gemma_v1",
      supportedOutputDimensions = listOf(256),
    )
    val unexpectedEmbedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = { listOf(unexpectedFirst, unexpectedSecond) },
    )

    val thrown = assertThrows(IllegalStateException::class.java) {
      runBlocking { unexpectedEmbedder.resolveDescriptor(allowDownload = true) }
    }
    assertThat(thrown.message).contains("Unexpected bug during selection")
    assertThat(unexpectedFirst.closed).isTrue()
    assertThat(unexpectedSecond.closed).isTrue()
  }

  @Test
  fun embed_throwsIllegalStateAndEvictsOnPermanentGenAiException(): Unit = runBlocking {
    val first = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onGenerateWithRequest = {
        throw GenAiException(
          "Unsupported",
          null,
          GenAiException.ErrorCode.NOT_SUPPORTED,
          Duration.ZERO,
        )
      },
    )
    val second = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
    )
    var calls = 0
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      modelsProvider = {
        calls += 1
        listOf(if (calls == 1) first else second)
      },
    )

    val thrown = assertThrows(IllegalStateException::class.java) {
      runBlocking { embedder.embed("first", EmbeddingTask.RETRIEVAL_QUERY) }
    }
    assertThat(thrown).isNotInstanceOf(EmbedderTransientException::class.java)
    assertThat(generateSequence<Throwable>(thrown) { it.cause }.any { it is GenAiException }).isTrue()
    assertThat(first.closed).isTrue()

    assertThat(embedder.embed("second", EmbeddingTask.RETRIEVAL_QUERY)).hasLength(256)
    assertThat(calls).isEqualTo(2)
    embedder.close()
    assertThat(second.closed).isTrue()
  }

  @Test
  fun close_waitsForInFlightDeprecationCheckBeforeClosingModel(): Unit = runBlocking {
    val deprecatedCheckStarted = CompletableDeferred<Unit>()
    val deprecatedCheckGate = CompletableDeferred<Unit>()
    val deprecationCalls = AtomicInteger(0)
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onIsDeprecated = {
        // First call happens during selectPreferredModel() inside acquireReadyModel().
        if (deprecationCalls.incrementAndGet() == 2) {
          deprecatedCheckStarted.complete(Unit)
          withContext(NonCancellable) { deprecatedCheckGate.await() }
        }
      },
    )
    val probeModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
    )
    val providerCalls = AtomicInteger(0)
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      deprecationCheckInterval = kotlin.time.Duration.ZERO,
      modelsProvider = { listOf(if (providerCalls.incrementAndGet() == 1) model else probeModel) },
    )
    withTimeout(5_000L) {
      supervisorScope {
        assertThat(embedder.resolveDescriptor(allowDownload = true))
          .isEqualTo(EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)))

        val checkJob = async { embedder.checkStatus() }
        deprecatedCheckStarted.await()

        embedder.close()
        assertThat(model.closed).isFalse()

        deprecatedCheckGate.complete(Unit)
        checkJob.await()
      }
    }
    assertThat(model.closed).isTrue()
    assertThat(model.closeCount.get()).isEqualTo(1)
    assertThat(probeModel.closed).isTrue()
  }

  @Test
  fun checkStatus_evictsAndClosesModelWhenIsDeprecatedThrowsRemoteException(): Unit = runBlocking {
    val deprecationCalls = AtomicInteger(0)
    val model = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
      onIsDeprecated = {
        // First call is selectPreferredModel(); second call is periodic checkStatus() probe.
        if (deprecationCalls.incrementAndGet() == 2) {
          throw android.os.RemoteException("Binder died during deprecation check")
        }
      },
    )
    val probeModel = FakeEmbeddingModel(
      signature = "embedding_gemma_v2",
      supportedOutputDimensions = listOf(256),
    )
    val providerCalls = AtomicInteger(0)
    val embedder = MlKitGenAiEmbedder(
      targetDimension = 256,
      deprecationCheckInterval = kotlin.time.Duration.ZERO,
      modelsProvider = { listOf(if (providerCalls.incrementAndGet() == 1) model else probeModel) },
    )

    assertThat(embedder.resolveDescriptor(allowDownload = true))
      .isEqualTo(EmbedderResolution.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)))

    assertThat(embedder.checkStatus())
      .isEqualTo(EmbedderStatus.Ready(EmbedderDescriptor("embedding_gemma_v2", 256)))
    assertThat(model.closed).isTrue()
    assertThat(model.closeCount.get()).isEqualTo(1)
    assertThat(providerCalls.get()).isEqualTo(2)
    assertThat(probeModel.closed).isTrue()
  }

  private class FakeEmbeddingModel(
    private val signature: String,
    private val supportedOutputDimensions: List<Int>,
    private val status: Int = FeatureStatus.AVAILABLE,
    private val deprecated: Boolean = false,
    private val tokenLimit: Int = 256,
    private val onWarmup: () -> Unit = {},
    private val downloadFlow: Flow<DownloadStatus> = emptyFlow(),
    private val onGenerateEmbedding: suspend () -> Unit = {},
    private val onGenerateWithRequest: (suspend (EmbeddingRequest) -> EmbeddingResult)? = null,
    private val onIsDeprecated: suspend () -> Unit = {},
    private val onGetModelSignature: () -> Unit = {},
  ) : EmbeddingModel {
    var warmupCount: Int = 0
      private set
    var downloadCount: Int = 0
      private set
    val signatureReadCount = AtomicInteger(0)

    @Volatile
    var closed: Boolean = false
      private set
    val closeCount = AtomicInteger(0)

    override suspend fun checkStatus(): Int = status

    override fun download(): Flow<DownloadStatus> {
      downloadCount += 1
      return downloadFlow
    }

    override suspend fun warmup() {
      warmupCount += 1
      onWarmup()
    }

    override suspend fun getTokenLimit(): Int = tokenLimit

    override suspend fun countTokens(request: EmbeddingRequest): CountTokensResponse =
      CountTokensResponse(1)

    override suspend fun generateEmbedding(request: EmbeddingRequest): EmbeddingResult {
      onGenerateWithRequest?.let { return it(request) }
      onGenerateEmbedding()
      val dim = request.outputDimension ?: supportedOutputDimensions.first()
      val vec = FloatArray(dim).apply { this[0] = 1f }
      return EmbeddingResult(EmbeddingVector(vec), signature)
    }

    override suspend fun getModelSignature(): String {
      signatureReadCount.incrementAndGet()
      onGetModelSignature()
      return signature
    }

    override suspend fun getMetadata(): EmbeddingMetadata =
      EmbeddingMetadata(
        dimension = supportedOutputDimensions.first(),
        supportedModalities = emptyList(),
        supportedOutputDimensions = supportedOutputDimensions,
      )

    override suspend fun isDeprecated(): Boolean {
      onIsDeprecated()
      return deprecated
    }

    override fun close() {
      closed = true
      closeCount.incrementAndGet()
    }
  }
}
