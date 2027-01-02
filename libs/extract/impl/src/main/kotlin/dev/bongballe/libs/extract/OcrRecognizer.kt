package dev.bongballe.libs.extract

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.LocaleList
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.bongballe.libs.model.NormalizedRect
import dev.bongballe.libs.model.TextBox
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

internal enum class OcrScript {
  LATIN,
  DEVANAGARI,
  CHINESE,
  JAPANESE,
  KOREAN,
}

internal fun resolveOcrScript(locales: List<Locale>): OcrScript {
  for (locale in locales) {
    val byScript = when (locale.script) {
      "Deva" -> OcrScript.DEVANAGARI
      "Hans", "Hant", "Hani" -> OcrScript.CHINESE
      "Jpan", "Hira", "Kana" -> OcrScript.JAPANESE
      "Kore", "Hang" -> OcrScript.KOREAN
      else -> null
    }
    if (byScript != null) return byScript

    val byLanguage = when (locale.language.lowercase(Locale.ROOT)) {
      "hi", "mr", "ne", "sa" -> OcrScript.DEVANAGARI
      "zh" -> OcrScript.CHINESE
      "ja" -> OcrScript.JAPANESE
      "ko" -> OcrScript.KOREAN
      else -> null
    }
    if (byLanguage != null) return byLanguage
  }
  return OcrScript.LATIN
}

internal data class OcrResult(val text: String, val textBoxes: List<TextBox>) {
  companion object {
    val EMPTY = OcrResult(text = "", textBoxes = emptyList())
  }
}

internal interface OcrRecognizer {
  suspend fun recognize(
    bitmap: Bitmap,
    allowScriptFallback: Boolean = false,
    recycleBitmap: Boolean = false,
  ): OcrResult
}

/**
 * Play Services ML Kit Text Recognition v2 wrapper that resolves the OCR script dynamically from
 * the device locale list (Latin, Devanagari, Chinese, Japanese, or Korean). Non-Latin models
 * recognize both Latin and the target script in one pass.
 *
 * When a script model throws [MlKitException], this wrapper triggers a deduplicated background
 * [ModuleInstallClient] download request. Indexing callers (`allowScriptFallback = false`) receive
 * [OcrUnavailableException] so degraded Latin results are never permanently cached as `INDEXED`;
 * interactive Share Clean callers (`allowScriptFallback = true`) fall back to Latin best-effort.
 *
 * Emits word-level [TextBox] coordinates (`line.elements`, falling back to `line` when elements
 * are absent) so Share Clean redacts exact sensitive tokens instead of full lines.
 */
internal class MlKitOcrRecognizer internal constructor(
  private val localesProvider: () -> List<Locale>,
  private val clientFactory: (OcrScript) -> TextRecognizer,
  private val moduleInstallRequester: (OcrScript, TextRecognizer, () -> Unit) -> Unit = { _, _, _ -> },
) : OcrRecognizer,
  Closeable {

  constructor(context: Context) : this(
    localesProvider = ::defaultDeviceLocales,
    clientFactory = ::createMlKitClient,
    moduleInstallRequester = { script, recognizer, onFailure ->
      requestPlayServicesModuleInstall(context.applicationContext, script, recognizer, onFailure)
    },
  )

  private val recognizers = ConcurrentHashMap<OcrScript, TextRecognizer>()
  private val installRequested = ConcurrentHashMap.newKeySet<OcrScript>()

  @Suppress("TooGenericExceptionCaught")
  override suspend fun recognize(
    bitmap: Bitmap,
    allowScriptFallback: Boolean,
    recycleBitmap: Boolean,
  ): OcrResult {
    val recycled = AtomicBoolean(false)
    fun recycleSafely() {
      if (recycleBitmap && recycled.compareAndSet(false, true) && !bitmap.isRecycled) {
        bitmap.recycle()
      }
    }
    if (bitmap.width <= 0 || bitmap.height <= 0) {
      recycleSafely()
      return OcrResult.EMPTY
    }
    val imageWidth = bitmap.width
    val imageHeight = bitmap.height
    var inFlightTask: Task<Text>? = null
    return try {
      val startMark = TimeSource.Monotonic.markNow()
      val inputImage = InputImage.fromBitmap(bitmap, 0)
      val desiredScript = resolveOcrScript(localesProvider())
      var usedScript = desiredScript
      val primaryRecognizer = getOrCreateRecognizer(desiredScript)

      val result: Text = try {
        val task = primaryRecognizer.process(inputImage)
        inFlightTask = task
        task.awaitResult().also { inFlightTask = null }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: MlKitException) {
        inFlightTask = null
        requestModuleInstallOnce(desiredScript, primaryRecognizer)
        if (desiredScript != OcrScript.LATIN && allowScriptFallback) {
          logcat(LogPriority.WARN) {
            "OCR script $desiredScript failed (code=${e.errorCode}); falling back to LATIN: ${e.asLog()}"
          }
          usedScript = OcrScript.LATIN
          recognizeWithLatinFallback(
            inputImage = inputImage,
            onTaskStarted = { inFlightTask = it },
            onTaskFinished = { inFlightTask = null },
          )
        } else {
          logcat(LogPriority.WARN) {
            "OCR script $desiredScript unavailable (code=${e.errorCode}): ${e.asLog()}"
          }
          throw OcrUnavailableException(
            message = "OCR model unavailable for $desiredScript (code=${e.errorCode})",
            scriptName = desiredScript.name,
            cause = e,
          )
        }
      } catch (e: Exception) {
        inFlightTask = null
        if (desiredScript != OcrScript.LATIN && allowScriptFallback) {
          logcat(LogPriority.WARN) {
            "OCR script $desiredScript failed; falling back to LATIN: ${e.asLog()}"
          }
          usedScript = OcrScript.LATIN
          recognizeWithLatinFallback(
            inputImage = inputImage,
            onTaskStarted = { inFlightTask = it },
            onTaskFinished = { inFlightTask = null },
          )
        } else {
          logcat(LogPriority.ERROR) {
            "OCR failed for script=$desiredScript ${imageWidth}x$imageHeight: ${e.asLog()}"
          }
          throw e
        }
      }

      val mapped = mapMlKitResult(result, imageWidth, imageHeight)
      val elapsedMs = startMark.elapsedNow().inWholeMilliseconds
      logcat(LogPriority.DEBUG) {
        "OCR complete: script=$usedScript, desired=$desiredScript, ${imageWidth}x$imageHeight, " +
          "elapsedMs=$elapsedMs, chars=${mapped.text.length}, boxes=${mapped.textBoxes.size}"
      }
      mapped
    } finally {
      val pending = inFlightTask
      if (recycleBitmap) {
        if (pending != null) {
          pending.addOnCompleteListener(DIRECT_EXECUTOR) { recycleSafely() }
        } else {
          recycleSafely()
        }
      }
    }
  }

  private suspend fun recognizeWithLatinFallback(
    inputImage: InputImage,
    onTaskStarted: (Task<Text>) -> Unit,
    onTaskFinished: () -> Unit,
  ): Text {
    val latinRecognizer = getOrCreateRecognizer(OcrScript.LATIN)
    var cancelled = false
    return try {
      val task = latinRecognizer.process(inputImage)
      onTaskStarted(task)
      task.awaitResult()
    } catch (ce: CancellationException) {
      cancelled = true
      throw ce
    } catch (fallbackError: MlKitException) {
      requestModuleInstallOnce(OcrScript.LATIN, latinRecognizer)
      throw OcrUnavailableException(
        message = "OCR fallback LATIN unavailable (code=${fallbackError.errorCode})",
        scriptName = OcrScript.LATIN.name,
        cause = fallbackError,
      )
    } finally {
      if (!cancelled) {
        onTaskFinished()
      }
    }
  }

  private fun getOrCreateRecognizer(script: OcrScript): TextRecognizer =
    recognizers.computeIfAbsent(script) { target ->
      logcat(LogPriority.INFO) { "Initializing Play Services ML Kit TextRecognizer for $target" }
      clientFactory(target)
    }

  private fun requestModuleInstallOnce(script: OcrScript, recognizer: TextRecognizer) {
    if (installRequested.add(script)) {
      moduleInstallRequester(script, recognizer) {
        installRequested.remove(script)
      }
    }
  }

  override fun close() {
    val keys = recognizers.keys.toList()
    for (key in keys) {
      recognizers.remove(key)?.close()
    }
    installRequested.clear()
  }

  internal companion object {
    fun mapMlKitResult(result: Text, imageWidth: Int, imageHeight: Int): OcrResult {
      if (imageWidth <= 0 || imageHeight <= 0) return OcrResult.EMPTY
      val boxes = mutableListOf<TextBox>()
      val lines = mutableListOf<String>()
      for (block in result.textBlocks) {
        for (line in block.lines) {
          val lineText = line.text.trim()
          if (lineText.isEmpty()) continue
          lines.add(lineText)
          val elementBoxes = line.elements.mapNotNull { element ->
            val word = element.text.trim()
            val rect = element.boundingBox?.let { normalizeBoundingBox(it, imageWidth, imageHeight) }
            if (word.isNotEmpty() && rect != null) TextBox(text = word, bounds = rect) else null
          }
          if (elementBoxes.isNotEmpty()) {
            boxes.addAll(elementBoxes)
          } else {
            val rect = line.boundingBox?.let { normalizeBoundingBox(it, imageWidth, imageHeight) }
            if (rect != null) {
              boxes.add(TextBox(text = lineText, bounds = rect))
            }
          }
        }
      }
      val fullText = if (lines.isNotEmpty()) lines.joinToString("\n") else result.text.trim()
      return OcrResult(text = fullText, textBoxes = boxes)
    }

    fun normalizeBoundingBox(rect: Rect, imageWidth: Int, imageHeight: Int): NormalizedRect? {
      if (imageWidth <= 0 || imageHeight <= 0) return null
      val left = (rect.left.toFloat() / imageWidth).coerceIn(0f, 1f)
      val top = (rect.top.toFloat() / imageHeight).coerceIn(0f, 1f)
      val right = (rect.right.toFloat() / imageWidth).coerceIn(left, 1f)
      val bottom = (rect.bottom.toFloat() / imageHeight).coerceIn(top, 1f)
      if (right <= left || bottom <= top) return null
      return NormalizedRect(left = left, top = top, right = right, bottom = bottom)
    }
  }
}

internal fun defaultDeviceLocales(): List<Locale> {
  val localeList = LocaleList.getDefault()
  return List(localeList.size()) { index -> localeList.get(index) }
}

@Suppress("TooGenericExceptionCaught")
private fun requestPlayServicesModuleInstall(
  appContext: Context,
  script: OcrScript,
  recognizer: TextRecognizer,
  onFailure: () -> Unit,
) {
  try {
    val request = ModuleInstallRequest.newBuilder().addApi(recognizer).build()
    ModuleInstall.getClient(appContext)
      .installModules(request)
      .addOnSuccessListener { response ->
        logcat("MlKitOcrRecognizer", LogPriority.INFO) {
          "Requested ML Kit OCR module install for $script: alreadyInstalled=${response.areModulesAlreadyInstalled()}"
        }
      }
      .addOnFailureListener { error ->
        onFailure()
        logcat("MlKitOcrRecognizer", LogPriority.WARN) {
          "Failed to request ML Kit OCR module install for $script: ${error.asLog()}"
        }
      }
      .addOnCanceledListener {
        onFailure()
        logcat("MlKitOcrRecognizer", LogPriority.WARN) {
          "ML Kit OCR module install request cancelled for $script"
        }
      }
  } catch (e: Exception) {
    onFailure()
    logcat("MlKitOcrRecognizer", LogPriority.WARN) {
      "ModuleInstallClient unavailable for ML Kit OCR script $script: ${e.asLog()}"
    }
  }
}

internal fun createMlKitClient(script: OcrScript): TextRecognizer =
  when (script) {
    OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    OcrScript.DEVANAGARI -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
  }

private val DIRECT_EXECUTOR = Executor(Runnable::run)

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
  addOnSuccessListener(DIRECT_EXECUTOR) { value ->
    if (continuation.isActive) {
      continuation.resume(value)
    }
  }
  addOnFailureListener(DIRECT_EXECUTOR) { error ->
    if (continuation.isActive) {
      continuation.resumeWithException(error)
    }
  }
  addOnCanceledListener(DIRECT_EXECUTOR) {
    continuation.cancel()
  }
}
