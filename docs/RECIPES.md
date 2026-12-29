# Implementation Recipes

Implementation recipes for the active V1 stack. Production code must follow `AGENTS.MD` (Metro DI,
injected dispatchers, Foundry modules); snippets below focus on API integration. See
[TECH](TECH.md) §6 for known gotchas.

---

## 1. A2UI (Compose renderer)

**Gradle:** `androidx.a2ui.compose:compose-runtime`, `androidx.a2ui.compose:compose-ui`,
`androidx.compose.material3:material3-a2ui` (1.0.0-alpha02), plus `kotlinx-serialization-json`.

**Processor (ViewModel)**
```kotlin
private val parser = A2uiMessageParser()
private val processor = A2uiMessageProcessor(catalogs = listOf(catalog))
val surfaces: StateFlow<List<A2uiSurfaceModel>> = processor.activeSurfaces

init {
  viewModelScope.launch(defaultDispatcher) { processor.collectMessages() }
  viewModelScope.launch {
    processor.outboundEvents.collect { m ->
      when (m) {
        is A2uiClientEventMessage -> onAction(m.surfaceId, m.type, m.context) // button events
        is A2uiClientErrorMessage -> Log.w(TAG, "A2UI error ${m.surfaceId}: ${m.message}")
        else -> {}
      }
    }
  }
}
fun show(json: String) = processor.processInput(parser, json)
```

**Catalog.** Extend the Material 3 Basic Catalog with custom components (PRODUCT §3.6), keeping
remote media renderers and URL opening inert:
```kotlin
fun catalog(): A2uiCatalog = materialA2uiBasicCatalogV1(
  image = MaterialA2uiBasicCatalogV1Defaults.image(NoImage),
  video = MaterialA2uiBasicCatalogV1Defaults.video(NoVideo),
  audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer(NoAudio),
  functions = NoUrlFunctions, // A2uiBasicCatalogV1.Functions with openUrl = no-op
)
```

**Rendering:** `A2uiSurface(surfaceModel = surface, modifier = Modifier.fillMaxWidth())` per surface.

**Message shape (v0.9).** A surface is `createSurface`, then `updateComponents` with a **flat
adjacency list** rooted at the component with id `root`:
```json
{"version":"v0.9","createSurface":{"surfaceId":"answer-7",
  "catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}}
{"version":"v0.9","updateComponents":{"surfaceId":"answer-7","components":[
  {"id":"root","component":"Card","child":"body"},
  {"id":"body","component":"Column","children":["answer","src_0"]},
  {"id":"answer","component":"Text","text":"Your lease ends Dec 31, 2026.","variant":"body"},
  {"id":"src_0","component":"Button","child":"src_0_label","variant":"borderless",
   "action":{"event":{"name":"open_document","context":{"documentId":"Documents/lease.pdf","page":1}}}},
  {"id":"src_0_label","component":"Text","text":"lease-2026.pdf · p.1","variant":"body"}]}}
{"version":"v0.9","deleteSurface":{"surfaceId":"answer-7"}}
```
- Re-send `updateComponents` with the same ids to re-render in place (for example, Trash -> Undo).
- Keep Button content to one line: its pill shape clips taller content.
- An event's `name` and literal `context` come back unchanged in `A2uiClientEventMessage`.

---

## 2. ObjectBox vector database (HNSW)

**Gradle**
```kotlin
// root: id("io.objectbox") version "6.0.0-beta3" apply false
plugins { alias(libs.plugins.ksp); alias(libs.plugins.objectbox) } // KSP present -> experimental KSP processor
dependencies { testImplementation("io.objectbox:objectbox-linux:6.0.0-beta3") } // or objectbox-macos on Mac
```
`gradle.properties`: `org.gradle.configuration-cache=false` (the plugin is not compatible with it).
Commit `objectbox-models/default.json` (it tracks UIDs).

**Entity with a vector index**
```kotlin
@Entity
class ChunkEntity(
  @Id var id: Long = 0,
  @Index var documentId: String = "",
  var page: Int = 0,
  var text: String = "",
  @HnswIndex(dimensions = EMBEDDING_DIMENSIONS, distanceType = VectorDistanceType.COSINE)
  var vector: FloatArray? = null,
)
```

**Store and queries**
```kotlin
val store = MyObjectBox.builder().androidContext(context).build() // app
val store = MyObjectBox.builder().baseDirectory(tempDir).build()  // JVM test, real store
val chunks = store.boxFor(ChunkEntity::class.java)

chunks.query(ChunkEntity_.vector.nearestNeighbors(queryVector, k)).build().use { q ->
  q.findWithScores().map { it.get() to (1f - it.score) } // score is cosine DISTANCE
}
```
- HNSW is approximate: oversample (`max(limit * 4, 40)`), then re-rank and filter in Kotlin.
- Hybrid ranking: `0.7 * cosine + 0.3 * BM25`, then a relevance cutoff.
- Changing embedding model or dimensions requires a schema update plus a full re-embed (tracked via
  `IndexFingerprint`).

---

## 3. Text extraction

**PDF:** use `PdfRenderer` on API 35+ and `PdfRendererPreV` on API 31-34 (SDK Extension S >= 13),
opening only the requested page range:
```kotlin
ParcelFileDescriptor.open(file, MODE_READ_ONLY).use { fd ->
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
    PdfRenderer(fd).use { r ->
      val numbers = maxOf(range.first, 1)..minOf(range.last, r.pageCount)
      numbers.map { n -> r.openPage(n - 1).use { p -> DocumentPage(n, p.textContents.joinToString("\n") { it.text }) } }
    }
  } else {
    PdfRendererPreV(fd).use { r ->
      val numbers = maxOf(range.first, 1)..minOf(range.last, r.pageCount)
      numbers.map { n -> r.openPage(n - 1).use { p -> DocumentPage(n, p.textContents.joinToString("\n") { it.text }) } }
    }
  }
}
```
Index large PDFs in batches (for example, 25 pages) so memory stays flat. When a PDF page has no
text layer (scanned PDF), render it to a `Bitmap` via `PdfRenderer` and pass it to on-device
Play Services OCR.

**On-Device Multi-Script OCR (All Images & Scanned PDFs):**
- Use **Play Services** ML Kit Text Recognition v2 (`com.google.android.gms:play-services-mlkit-text-recognition`
  for Latin and `text-recognition-devanagari` / `chinese` / `japanese` / `korean`) with manifest
  meta-data `com.google.mlkit.vision.DEPENDENCIES=ocr` and `ModuleInstallClient` for non-Latin scripts.
- Strip `com.google.android.datatransport.runtime.*` components in `AndroidManifest.xml` so ML Kit
  Clearcut telemetry cannot run.
- `TextRecognizer.process(InputImage.fromBitmap(bitmap, 0))` returns both text and word/line
  `Rect` bounding boxes needed for **Share Clean**.

**Share Clean (Permanent Flattening & Watermarking):**
- Draw the source `Bitmap` (or rendered PDF page at ~150–200 DPI) onto a mutable `Canvas`, paint
  solid black `Rect`s directly over redacted regions, and draw optional diagonal watermark text.
- Export images with `Bitmap.compress()` to a fresh cache file (automatically strips EXIF/GPS).
- Export PDFs by drawing each flattened page `Bitmap` into a new `android.graphics.pdf.PdfDocument`
  (rasterized output guarantees zero hidden text layers or PDF metadata).

**DOCX (zero dependencies):** `ZipInputStream` -> `word/document.xml` -> `XmlPullParser`:
- `w:t` gives text, `w:tab` a tab, `w:br`/`w:cr` a newline, the end of `w:p` a paragraph break
- skip `w:tabs` (tab stop definitions)
- a non-zip file or a missing `document.xml` is an error, not an empty document

---

## 4. Background indexing (WorkManager)

Keep `DocumentIndexer` in `:data:index` free of WorkManager; wrap it in a thin `CoroutineWorker`
in `:app`:
```kotlin
class IndexWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
  override suspend fun doWork(): Result {
    if (!Environment.isExternalStorageManager()) return Result.failure()
    setForeground(foregroundInfo(index.progress.value))
    return try {
      coroutineScope {
        // StateFlow conflates, so a slow collector throttles the notification naturally.
        val notifier = launch { index.progress.collect { setForeground(foregroundInfo(it)); delay(1_000) } }
        index.rebuild(); notifier.cancel()
      }
      Result.success()
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.retry() }
  }
  // ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC),
  // with a "Stop" action from WorkManager.createCancelPendingIntent(id)
}
```
```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<service android:name="androidx.work.impl.foreground.SystemForegroundService"
    android:foregroundServiceType="dataSync" tools:node="merge" />
```
- **Incremental:** skip files whose size and mtime are unchanged (stat only), and hash only
  changed ones.
- Android 15+ limits `dataSync` time per day, and Android 16+ counts long-running workers against
  the job quota.

---

## 5. Android platform recipes

- **All files access:**
  - Check `Environment.isExternalStorageManager()`; ask with
    `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` + `package:` URI.
  - Re-check on `ON_RESUME`.
  - Dev shortcut: `adb shell appops set <pkg> MANAGE_EXTERNAL_STORAGE allow`.
  - Covers `Android/media` (WhatsApp/Telegram documents), not `Android/data`.
- **FileProvider share/open:**
  - `FileProvider.getUriForFile(ctx, "$pkg.provider", file)`, with `<external-path>` entries for
    each scanned root.
  - Share: `ACTION_SEND` + `EXTRA_STREAM` + `FLAG_GRANT_READ_URI_PERMISSION`, and set `clipData`
    so the grant survives `Intent.createChooser`.
  - Add `FLAG_ACTIVITY_NEW_TASK` when starting from a non-Activity context.
- **Add to calendar, with no permission:**
  ```kotlin
  Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
    .putExtra(CalendarContract.Events.TITLE, title)
    .putExtra(CalendarContract.Events.DESCRIPTION, context)
    .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
  ```
  Catch `ActivityNotFoundException`. The same intent works as a notification action
  (`PendingIntent.getActivity`, `FLAG_IMMUTABLE`).
- **Deadline extraction:** look for a cue word in the sentence (expire, renew, due, valid until,
  appointment, next service, ends), then take the date right **after** the cue. Formats:
  "March 3, 2027", "Mar 3, 2027", "2027-03-03", "03/03/2027", "March 2027". Guard against amounts
  and phone numbers.
