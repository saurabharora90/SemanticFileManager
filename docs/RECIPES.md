# Ship Docs: Recipes

Working setups distilled from the Oct 2026 prototype (Pixel 11 Pro, Android 17). Each recipe is the
minimum that worked, plus the gotchas. Versions are in [TECH](TECH.md) §6, traps in
[PITFALLS](PITFALLS.md). Production code must follow `AGENTS.MD` (Metro DI, injected dispatchers,
Foundry modules); the snippets below show the integration, not the house style.

---

## 1. AppFunctions (tools for the in-app agent)

**Gradle**
```kotlin
plugins { alias(libs.plugins.ksp) }
dependencies {
  implementation("androidx.appfunctions:appfunctions:1.0.0-alpha13") // pinned, see PITFALLS
  ksp("androidx.appfunctions:appfunctions-compiler:1.0.0-alpha13")
}
// compileSdk 37, minSdk 36
```

**Service entry point.** Declare exactly one. KSP generates the concrete service class
(`serviceName`) and `assets/<appFunctionXmlFileName>.xml`.
```kotlin
@AppFunctionServiceEntryPoint(
  serviceName = "DocumentToolsService",
  appFunctionXmlFileName = "document_tools_service",
)
abstract class DocumentAppFunctions : AppFunctionService() {
  private val index by lazy { /* get from the DI graph via applicationContext */ }

  /**
   * Searches the user's documents by meaning. (The KDoc IS the tool description the model sees:
   * say what the function does, never how the agent should behave.)
   *
   * @param query What to look for.
   * @param maxResults 0 for the default.
   */
  @AppFunctionDeclaration(isDescribedByKDoc = true)
  suspend fun searchDocuments(query: String, maxResults: Int = 0): List<SearchResult> = tool {
    if (query.isBlank()) throw AppFunctionInvalidArgumentException("query must not be blank.")
    index.search(query, if (maxResults == 0) 5 else maxResults).map { it.toSearchResult() }
  }

  // v1: EVERY function is self-only, so external agents (Gemini) can't call it.
  @OptIn(ExperimentalAppFunctionsApi::class)
  @AppFunctionDeclaration(isDescribedByKDoc = true)
  @AppFunctionAccessLevel(level = AppFunctionMetadata.ACCESS_LEVEL_SELF, isCompatEnforcementEnabled = true)
  suspend fun trashDocument(documentId: String): TrashedDocument = tool { /* ... */ }

  // Map every failure to an AppFunctionException; anything else reaches the caller as an opaque
  // AppFunctionAppUnknownException. Don't swallow cancellation.
  private suspend fun <T> tool(block: suspend () -> T): T = withContext(ioDispatcher) {
    try { block() }
    catch (e: AppFunctionException) { throw e }
    catch (e: CancellationException) { throw e }
    catch (e: Exception) { throw AppFunctionAppUnknownException("Document index error: ${e.message}") }
  }
}
```

**Serializable results.** Inline KDoc on every property (class-level `@param` is ignored), all
`val`s in the primary constructor.
```kotlin
@AppFunctionSerializable(isDescribedByKDoc = true)
data class SearchResult(
  /** Identifier to pass to readDocument. */
  val documentId: String,
  /** 1-based page of the snippet. */
  val pageNumber: Int,
  val snippet: String,
)
```
Supported types: primitives, `String`, `List` of supported types, `@AppFunctionSerializable`
classes, `Uri`, `PendingIntent`, `java.time` types. Optional params must be nullable, primitive,
list or array; the library passes the *empty* value, not your declared default.

**Manifest**
```xml
<service
    android:name=".tools.DocumentToolsService"
    android:permission="android.permission.BIND_APP_FUNCTION_SERVICE"
    android:exported="true">
    <property android:name="android.app.appfunctions.schema" android:value="app_functions_schema.xsd" />
    <property android:name="android.app.appfunctions.v2" android:value="document_tools_service.xml" />
    <intent-filter><action android:name="android.app.appfunctions.AppFunctionService" /></intent-filter>
</service>
<property android:name="android.app.appfunctions.app_metadata" android:resource="@xml/app_metadata" />
```

**`res/xml/app_metadata.xml`.** On alpha13 the attribute is `appfn:description` (beta01 renamed it
to `appfn:instructions`). Use `&#10;` for line breaks; raw newlines collapse.
```xml
<AppFunctionAppMetadata xmlns:appfn="http://schemas.android.com/apk/androidx.appfunctions"
    appfn:description="What the app does.&#10;&#10;Operational patterns:&#10;- Use 'searchDocuments' ..."
    appfn:displayDescription="@string/app_functions_display_description" />
```

**Verify on device**
```bash
adb shell cmd app_function list-app-functions --package <pkg>
adb shell "cmd app_function execute-app-function --package <pkg> \
  --function '<fully.qualified.EntryPointClass>#searchDocuments' \
  --parameters '{\"query\":\"monthly rent\"}' --brief-yaml --timeout-duration 120"
```
Self-only functions called from the shell must fail with "Execution denied".

---

## 2. On-device agent (ML Kit GenAI Agent API, Gemini Nano)

**Gradle:** `implementation("com.google.mlkit:genai-agent:1.0.0-alpha1")`. It only works with
appfunctions **alpha13**.

**Agent with our AppFunctions as tools.** Use the discovery path so you can wrap tools, and don't
also call `enableAppFunctions(true)` (that registers duplicates).
```kotlin
val tools = AppFunctionAgentTools.discover(context).map { tool ->
  if (tool.name.substringAfterLast('#') == "trashDocument") ConfirmingTool(tool, ::askUser) else tool
}
Log.i(TAG, "Agent tools: ${tools.map { it.name }}") // [] means discovery failed (see PITFALLS)
val agent = Agent.builder().setName("ShipDocs").setInstructions(INSTRUCTIONS).addTools(tools).build()
val runner = AgentRunner(context, agent)
var session = runner.getOrCreateSession("chat-$generation") // bump generation to reset
```

**Human in the loop**
```kotlin
class ConfirmingTool(delegate: AgentTool, private val confirm: suspend (Map<String, Any>) -> Boolean) :
  AgentTool(delegate) {
  override suspend fun execute(args: Map<String, Any>): Map<String, Any?> {
    if (!confirm(args)) return mapOf("status" to "CANCELLED_BY_USER",
      "message" to "The user declined. Do not retry unless they ask again.")
    return checkNotNull(delegate).execute(args)
  }
}
```

**Running a turn**
```kotlin
session.runAsync(Content.builder().text(prompt).build())
  // A display tool's answer ends the turn; otherwise Nano keeps calling it to MAX_TURNS.
  .transformWhile { e -> emit(e); !(e is AgentEvent.FunctionResponse && shortName(e.name) in DISPLAY_TOOLS) }
  .collect { e ->
    when (e) {
      is AgentEvent.TextMessage -> onText(filter.push(e.text), e.isPartial) // strip <ctrlN> markup
      is AgentEvent.FunctionCall -> recordCall(shortName(e.name), e.args)    // names may be fully qualified
      is AgentEvent.FunctionResponse -> recordResult(shortName(e.name), e.response)
      else -> {} // AgentEvent is non-exhaustive
    }
  }
```
- **Errors** (`GenAiException.errorCode`):
  - `REQUEST_TOO_LARGE` (12): close the session, start a new one, retry once
  - `MAX_TURNS_EXCEEDED` (-112)
  - `NOT_AVAILABLE` (8), `BUSY` (9)
  - `BACKGROUND_USE_BLOCKED` (30): Nano only runs while our app is in the foreground
- **Present once per turn:** record tool events during the turn and build the UI at the end.
- **Control tokens:** Nano streams `<ctrlN>call:tool{...}<ctrlN+1>` inside partial text. Filter
  spans from `<ctrlN>` to `<ctrl(N+1)>`, buffering across deltas.
- **Session:** close it in `onCleared()`.

---

## 3. A2UI (Compose renderer)

**Gradle:** `androidx.a2ui.compose:compose-runtime`, `androidx.a2ui.compose:compose-ui`,
`androidx.compose.material3:material3-a2ui` (all 1.0.0-alpha02), plus
`kotlinx-serialization-json`. `material3-a2ui` pulls Compose 1.13 alphas, which need **AGP ≥ 9.1**.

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

**Catalog.** The Material 3 Basic Catalog, with media renderers and URL opening made inert because
we don't render remote media:
```kotlin
fun catalog(): A2uiCatalog = materialA2uiBasicCatalogV1(
  image = MaterialA2uiBasicCatalogV1Defaults.image(NoImage),
  video = MaterialA2uiBasicCatalogV1Defaults.video(NoVideo),
  audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer(NoAudio),
  functions = NoUrlFunctions, // A2uiBasicCatalogV1.Functions with openUrl = no-op
)
```
v1 adds custom components on top (PRODUCT §3.6); see the `implement-components` docs.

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
- Re-send `updateComponents` with the same ids to re-render in place (e.g. Trash → Undo).
- The Basic Catalog has no Table: build tables from Column/Row/Text and a Divider.
- Keep Button content to one line: its pill shape clips taller content.
- An event's `name` and literal `context` come back unchanged in `A2uiClientEventMessage`.

---

## 4. ObjectBox vector database (HNSW)

**Gradle**
```kotlin
// root: id("io.objectbox") version "6.0.0-beta3" apply false
plugins { alias(libs.plugins.ksp); alias(libs.plugins.objectbox) } // KSP present → experimental KSP processor
dependencies { testImplementation("io.objectbox:objectbox-macos:6.0.0-beta3") } // JVM tests on the dev Mac
```
`gradle.properties`: `org.gradle.configuration-cache=false`. The plugin isn't compatible with it.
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
val store = MyObjectBox.builder().androidContext(context).build()          // app
val store = MyObjectBox.builder().baseDirectory(tempDir).build()           // JVM test, real store
val chunks = store.boxFor(ChunkEntity::class.java)

chunks.query(ChunkEntity_.vector.nearestNeighbors(queryVector, k)).build().use { q ->
  q.findWithScores().map { it.get() to (1f - it.score) } // score is cosine DISTANCE
}
```
- HNSW is approximate: oversample (`max(limit*4, 40)`), then re-rank and filter in Kotlin.
- Changing embedding dimensions means a schema change plus a full re-embed (bump `INDEX_VERSION`).

---

## 5. Text extraction

**PDF:** platform `PdfRenderer` (API 35+), opening only the pages you need:
```kotlin
ParcelFileDescriptor.open(file, MODE_READ_ONLY).use { fd ->
  PdfRenderer(fd).use { r ->
    val numbers = maxOf(range.first, 1)..minOf(range.last, r.pageCount)
    numbers.map { n -> r.openPage(n - 1).use { p -> Page(n, p.textContents.joinToString("\n") { it.text }) } }
  }
}
```
Index large PDFs in batches (e.g. 25 pages) so memory stays flat. Scanned PDFs (no text layer)
return blank pages.

**DOCX, with no dependencies:** `ZipInputStream` → `word/document.xml` → `XmlPullParser`:
- `w:t` gives text, `w:tab` a tab, `w:br`/`w:cr` a newline, the end of `w:p` a paragraph break
- skip `w:tabs` (tab stop definitions)
- a non-zip file or a missing `document.xml` is an error, not an empty document

---

## 6. Embeddings (prototype: MediaPipe; v1: EmbeddingGemma on LiteRT)

Prototype (to be replaced; MediaPipe pulls in telemetry):
```kotlin
TextEmbedder.createFromOptions(context, TextEmbedderOptions.builder()
  .setBaseOptions(BaseOptions.builder().setModelAssetPath("universal_sentence_encoder.tflite").build())
  .setL2Normalize(true).build())
```
- Put every native call behind a **process-wide** lock. Two embedders starting concurrently crash.
- `androidResources { noCompress += "tflite" }`.
- The USE output is 100 dimensions.
- Embed chunks with a context prefix (`"<file title> (page N): <chunk>"`) but store and show the
  raw text.
- Hybrid ranking helped a lot: `0.7·cosine + 0.3·BM25`, then a relevance cutoff.

---

## 7. Background indexing (WorkManager, long-running)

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
// enqueueUniqueWork("index-documents", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<IndexWorker>()...)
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
- Android 15+ limits dataSync time per day, and Android 16+ counts long-running workers against
  the job quota.

---

## 8. Small ones

- **All files access:**
  - Check `Environment.isExternalStorageManager()`; ask with
    `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` + `package:` URI.
  - Re-check on `ON_RESUME`.
  - Dev shortcut: `adb shell appops set <pkg> MANAGE_EXTERNAL_STORAGE allow`.
  - It covers `Android/media` (WhatsApp/Telegram documents), not `Android/data`.
- **FileProvider share/open:**
  - `FileProvider.getUriForFile(ctx, "$pkg.files", file)`, with `<external-path>` entries for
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
- **Deadline extraction:** a cue word in the sentence (expire, renew, due, valid until,
  appointment, next service, ends), then take the date right **after** the cue. Formats:
  "March 3, 2027", "Mar 3, 2027", "2027-03-03", "03/03/2027", "March 2027". Guard against amounts
  and phone numbers.
