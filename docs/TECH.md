# Technical Architecture

How the product is built. For *what* and *why*, see [PRODUCT](PRODUCT.md). For UX and surfaces,
see [DESIGN](DESIGN.md). For implementation snippets, see [RECIPES](RECIPES.md).

---

## 1. Target Architecture (Two-Tier, Documents On-Device)

Decoupling fast deterministic features from the heavy LLM keeps daily UX under 100 ms and allows
core V1 capabilities (File Manager, OCR, Hybrid Search, Share Clean, Deadlines, Duplicates,
Living Dossiers) to run smoothly across Android 12+ devices, while system-managed Gemini Nano
(via Android AICore / ML Kit GenAI Prompt API) elevates Ask RAG, A2UI cards, comparisons, and
smart dossier labels on supported hardware with zero per-app model weights.

```text
+------------ user documents, extracted text, and index stay strictly on-device --------------+
| Tier 1: Fast & Deterministic (<100 ms, all Android 12+ devices)                             |
|   Extraction   PdfRenderer / PdfRendererPreV + DOCX (body + headers/footers) + Play Services|
|                multi-script OCR v2 (all images; locale-based script, PENDING on missing model)|
|   Share Clean  OCR bounding boxes + international PII detector + A4 Canvas/PdfDocument      |
|   Retrieval    ML Kit GenAI Embeddings (AICore) -> ObjectBox HNSW + candidate-chunk BM25 (RRF)|
|                (graceful BM25 keyword-only mode when AICore is unavailable)                 |
|   Insights     SHA-256 + dHash + cosine duplicates, international deadlines, c-TF-IDF       |
|                & embedding Dossier clusters                                                 |
+---------------------------------------------------------------------------------------------+
| Tier 2: Shared On-Device LLM (supported devices, zero per-app model download)               |
|   LLM + A2UI   Gemini Nano via Android AICore (ML Kit GenAI Prompt API, foreground-only)    |
|                -> schema-constrained A2UI / JSON (Ask RAG, comparisons, smart dossier labels)|
+---------------------------------------------------------------------------------------------+
  INTERNET is allowed for analytics, crash reporting, Play Services OCR downloads, and models.
  User documents, OCR text, filenames, matched PII, and ObjectBox data are never uploaded.
```

### 1.1 Storage Scanning, Trash & Extraction
- **Full primary external storage scan:** `DefaultFileStorageRepository.scanDocuments()` walks all
  of primary shared external storage via `walkTopDown()`, skipping dot-prefixed hidden directories
  and files (including `.semantic_file_manager_trash`), escaping symlinks, and
  `DEFAULT_EXCLUDED_RELATIVE_DIRS` (`Android/data`, `Android/obb`). There is no closed `ScanRoot`
  allowlist.
- **Extraction status:** Every discovered file's metadata is stored with `ExtractionStatus`:
  - `INDEXED`: extractable file processed successfully (including zero-chunk valid files).
  - `PENDING`: deferred camera image on `IMMEDIATE` sync or image awaiting Play Services OCR model download (`OcrUnavailableException`).
  - `METADATA_ONLY`: `DocumentType.OTHER` files (searchable by filename/path without text extraction).
  - `FAILED`: extractable files whose `pageCount` or `extractPages` threw `IOException` or `SecurityException`, so corrupt
    or encrypted documents stay searchable by filename and do not retry on every sync until modified.
- **30-day undoable Trash:** `:features:files` routes file and directory deletions through
  `FileStorageRepository.trashDocument()` (guarding against self-trashing the trash directory or its
  contents) and triggers `IndexSyncTrigger.requestImmediateSync()` on rename, move/copy, trash, and restore. Expired
  trash entries are purged after 30 days by `IndexWorker`.
- **Text-layer documents:** PDF via `PdfRenderer` (API 35+) / `PdfRendererPreV` (API 31 to 34);
  DOCX streams `word/document.xml`, `word/header*.xml`, and `word/footer*.xml` in a single zip pass
  with a shared cumulative byte cap (`AtomicLong`); TXT/MD/CSV via `DocumentTypeResolver` (shared by
  `DefaultDocumentAskRepository`).
- **All-image multi-script OCR:** Play Services ML Kit Text Recognition v2 (`19.0.2` Latin,
  `16.0.2` Devanagari, Chinese, Japanese, Korean) with manifest meta-data
  `com.google.mlkit.vision.DEPENDENCIES=ocr` and `ModuleInstallClient` for non-Latin scripts.
  `MlKitOcrRecognizer` resolves the script dynamically per call from the device locale, throws
  `OcrUnavailableException` during indexing when a script model is not yet installed (avoiding wrong-script
  garbled text), and allows best-effort Latin fallback during Share Clean.

### 1.2 Share Clean (On-Device Redaction & Flattening)
- **Entity detection:** Combines OCR word/line `Rect`s with regex + checksum validators covering
  SSN, `PiiKind.NATIONAL_ID` (including UK NINO and CA SIN), Luhn credit cards, international `+` and labeled local phone numbers
  (excluding ISO dates), email, routing/SWIFT/BIC/IFSC/sort-code/BSB/transit numbers, and addresses.
  Manual tap/drag boxes cover signatures/faces.
- **Permanent flattening:** Renders each page `Bitmap` onto an Android `Canvas`, paints opaque
  black rectangles directly over pixels, draws optional diagonal watermark text, and exports either
  a fresh PNG/JPEG (zero EXIF metadata) or a fresh `android.graphics.pdf.PdfDocument` (rasterized
  pages with zero hidden text layer). `exportCleanPdf` accepts per-page `pageSizesPt` and defaults
  to ISO A4 (`595 x 842 pt`, max long edge `842 pt`).

### 1.3 Embeddings, Dual-Path RRF Search & Living Dossiers
- **Production embedder:** `MlKitGenAiEmbedder` is bound directly to `TextEmbedder` in Metro
  (`@SingleIn(AppScope::class)`). `DeterministicHashEmbedder` is `@VisibleForTesting` only and is
  never bound in production.
- **Transient-safe keyword-only degradation:** `TextEmbedder.resolveDescriptor(allowDownload)` returns
  sealed `EmbedderResolution` (`Ready`, `Unavailable`, `TransientError`). Transient AICore failures
  preserve an existing vector index (`EmbedderTransientException` -> `Result.retry()`), while permanent
  incompatibility clears only document/chunk/fingerprint boxes (`clearIndexForReindex()`), preserving
  user dossiers and insights. Interactive queries pass `allowDownload = false`.
- **Dual-path RRF hybrid search:** `DefaultSearchRepository.search()` runs single-pass Unicode Okapi
  BM25 over vector-free candidate chunks (`store.findKeywordCandidateChunks()`), and runs ObjectBox
  HNSW (`nearestChunks`, cosine >= `0.20f`) when the fingerprint matches. Ranked lists are fused via
  Reciprocal Rank Fusion (`RRF_K = 60`), gated by `minScore`, and pick snippets from the stronger signal.
- **Two-tier sync & no-op short-circuit:** `IndexSyncMode.IMMEDIATE` indexes documents and non-camera
  images (including `DCIM/Screenshots`) immediately while deferring camera photos (`DCIM/...`) OCR,
  `dHash`, and SHA-256 to `IndexSyncMode.FULL` (periodic charging+idle sync or manual `"Scan photos now"`).
  SHA-256 is computed lazily on `sizeBytes` collisions with backfill. `DefaultDocumentIndexer.sync()`
  coalesces pending resyncs and short-circuits unchanged runs.
- **Living Dossiers:** Pure Kotlin agglomerative clustering (UPGMA) over document embeddings
  (capped at `1_500`), with an inverted-index sparse TF-IDF fallback (capped at `2_000`) when embeddings
  are absent. Cluster names are derived via c-TF-IDF with Unicode tokenization and zero hardcoded
  US life categories.

### 1.4 International Deadlines & Duplicates
- **Deadlines:** `DeadlineExtractor` caches `LocaleDateConfig` per locale tag and builds localized month
  lookup maps from `java.time.Month.entries` (`ENGLISH` + device locale). Supports ISO `YYYY-MM-DD`,
  month-first named, day-first named (including `15. März 2027` and `15 février 2027`), month-year
  (`YearMonth.atEndOfMonth()`), and numeric `DD/MM/YYYY` / `MM/DD/YYYY` / `DD.MM.YYYY` / `DD-MM-YYYY`
  disambiguated by value `> 12`, day-ordinal dot handling, or localized short date pattern. Uses
  multilingual clause-level positive/negative cue binding.
- **Duplicates & version chains:** Exact SHA-256, perceptual `dHash` images, month/number-guarded
  cosine near-duplicates (localized `Month.entries`), and version chains verified by cosine similarity
  (`>= 0.70f`) when vectors exist or same `parentFolder` when vectors are absent.

### 1.5 On-Device LLM: Gemini Nano via ML Kit GenAI Prompt API
- `com.google.mlkit:genai-prompt:1.0.0`, powered by the shared system-managed Gemini Nano model in
  Android AICore (zero per-app model weights downloaded into app storage).
- Runs foreground-only (`BACKGROUND_USE_BLOCKED` is enforced by AICore), so Ask RAG / A2UI and
  `DossierLabelEnricher` execute only while the app is active.

---

## 2. Device Support, Backup & Play Compliance

- **SDK levels:** `minSdk 31` (Android 12+), `compileSdk 37`, `targetSdk 37`.
- **Theme & RTL:** Intentional light-only theme (`SystemBarStyle.light`, `darkTheme = false`);
  `android:supportsRtl="true"` enabled.
- **Backup disabled:** `android:allowBackup="false"` plus explicit exclude-all rules for `root`,
  `file`, `database`, `sharedpref`, and `external` in both `data_extraction_rules.xml` and
  `backup_rules.xml`.
- **ML Kit telemetry stripped:** `AndroidManifest.xml` removes `TransportBackendDiscovery`,
  `JobInfoSchedulerService`, and `AlarmManagerSchedulerBroadcastReceiver` (`com.google.android.datatransport.runtime.*`)
  so Clearcut telemetry cannot run while `INTERNET` remains available for analytics, crash reporting,
  and Play Services model downloads.
- **Permissions:**
  - `INTERNET`: allowed for analytics, crash reporting, Play Services OCR downloads, and model delivery.
  - `MANAGE_EXTERNAL_STORAGE`: Play Console file-manager declaration + demo video.
  - `POST_NOTIFICATIONS` (requested once at runtime on API 33+ after storage access is granted).
  - `FOREGROUND_SERVICE_DATA_SYNC`: `IndexWorker` promotes lazily via a per-run conflated progress
    channel only once `IndexProgress.Indexing` reports `totalCount > 0`.
- **WorkManager scheduling:** `IndexWorkScheduler` schedules `IMMEDIATE` sync once on access grant
  (not on every `ON_RESUME`), `UNIQUE_MANUAL_FULL_SYNC` (`KEEP`, `FULL`) for `"Scan photos now"`,
  `UNIQUE_PERIODIC_SYNC` (`ExistingPeriodicWorkPolicy.UPDATE`, `FULL`, `INPUT_ENSURE_OBSERVER = true`),
  and splits `ensureMediaStoreObserverScheduled()` (`KEEP`, `IMMEDIATE`) from
  `rescheduleMediaStoreObserver()` (`APPEND_OR_REPLACE`, `IMMEDIATE`).
  Embedding quota retries use two isolated unique queues (`UNIQUE_QUOTA_RETRY` for immediate and
  `UNIQUE_QUOTA_RETRY_FULL` for manual full) with `ExistingWorkPolicy.KEEP` and
  `INPUT_IS_QUOTA_RETRY = true` on the first unconstrained quota failure; observer-triggered runs
  re-arm the observer directly on that branch. Constrained periodic runs
  (`INPUT_REQUIRE_CHARGING_IDLE = true`), repeat quota retries (`INPUT_IS_QUOTA_RETRY = true`), and
  non-positive retry delays return `Result.retry()` natively.
- **16 KB page-size alignment** for all native libraries (ObjectBox, ML Kit).

---

## 3. Codebase & Module Architecture

See [AGENTS.MD](../AGENTS.MD) for full DI (Metro), dispatcher injection, Foundry, and Roborazzi
testing rules.

- **Toolchain:** AGP 9.5.3, Gradle 9.9.4, Kotlin 2.5.0, Metro DI 1.6.1, Slack Foundry 0.37.5,
  Roborazzi, Spotless, Detekt, Android Lint, Dependency Guard.
- **CI** (`.github/workflows/ci.yml`): parallel `checks` (`spotlessCheck ciDetekt dependencyGuard :app:assembleDebug :app:assembleInternal :app:assembleRelease`), `lint` (`lintDebug`), and `tests` (`globalCiUnitTest globalCiVerifyRoborazzi`) jobs gated by a required `build` aggregator job.
- **Manual APK Builds** (`.github/workflows/build-apk.yml`): `workflow_dispatch` with `patch`/`minor`/`major` bump, reads/updates `version.properties`, decodes the release keystore from GitHub Secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`), builds the R8-minified `internal` APK (debug tools enabled, `SemanticFileManager (internal)` label), uses read-only Gradle cache (`cache-read-only: true`), uploads versioned internal APK + R8 mapping artifacts, pushes `vX.Y.Z` tag, and opens an auto-merge version-bump PR.
  - **`internal` variant invariant (intentional):** `internal` shares `applicationId` (`dev.bongballe.semanticfilemanager`) and the release signing key with `release` (distinguished by the `SemanticFileManager (internal)` label) so dogfood builds upgrade in place without losing the ObjectBox index or `MANAGE_EXTERNAL_STORAGE` grant. Tradeoff: `internal` and `release` cannot be installed side-by-side, and an `internal` APK can replace a `release` install (keep release vs. internal artifacts clearly separated).
  - **R8 log retracing:** Both `internal` and `release` run R8 full-mode optimization. Core navigation, bug-report, and Ask logs use explicit `LOG_TAG` / `logName` labels; use the uploaded `mapping.txt` artifact to retrace stack traces and any untagged obfuscated `logcat` class tags in internal bug reports.
- **Strict layering (`:app --> :features:* --> :data:* --> :libs:*`):**
  - `:libs:base`: coroutine dispatchers and DI qualifiers.
  - `:libs:model`: pure domain models (`DocumentMetadata`, `ExtractionStatus`, `IndexSyncMode`, `IndexFingerprint`, etc.).
  - `:libs:extract`: PDF (`PdfRenderer`/`PdfRendererPreV`), DOCX (body + headers/footers), TXT/MD,
    multi-script Play Services ML Kit OCR v2 (`ModuleInstallClient`), and chunker.
  - `:libs:redact`: international PII entity detector (`PiiKind.NATIONAL_ID`, `+` phones, SWIFT/BIC/IFSC/BSB/sort code/transit)
    and A4-default `Canvas`/`PdfDocument` Share Clean flattener.
  - `:libs:theme`, `:libs:design`, `:libs:testing:screenshot`, `:libs:testing:roborazzi`.
  - `:data:files`: full primary external storage scan with default exclusions, file ops,
    SHA-256 / `dHash`, 30-day undoable Trash (files & directories), `FileProvider` helpers.
  - `:data:embedding`: `EmbedderResolution` contract, Metro-bound `MlKitGenAiEmbedder` with
    dimension safety and transient/permanent error separation, `@VisibleForTesting` `DeterministicHashEmbedder`.
  - `:data:index`: ObjectBox HNSW (`CURRENT_INDEX_VERSION = 5`, separate `ChunkVectorEntity` HNSW vectors, `ChunkEntity.searchText`
    Unicode case-insensitive prioritized candidate queries: multi-term AND -> filename -> rarest-term backfill),
    `IndexSyncTrigger`, `DocumentIndexer` with two-tier sync and bounded resync coalescing, dual-path RRF hybrid
    search, international deadlines, duplicate/version-chain detection, sparse TF-IDF & c-TF-IDF dossiers.
  - `:data:llm`: shared Gemini Nano (ML Kit GenAI Prompt API via Android AICore) pipelines sharing
    `DocumentTypeResolver`.
  - `:features:files`: 4-lens file browser (`Folders`, `Collections`, `Types`, `Trash`), multi-select,
    dossier CRUD, `FileStorageRepository.trashDocument()`, and `IndexSyncTrigger`.
  - `:app`: Metro `AppGraph`, Navigation 3 (2-tab + floating Command Bar shell), `IndexStatusCard`
    deferred camera/OCR messaging, WorkManager wiring (`IndexWorkScheduler`, `IndexWorker`),
    foreground `DossierLabelEnricher`, `POST_NOTIFICATIONS` request, backup-disabled and
    `datatransport`-stripped manifest.

---

## 4. Key Gotchas & Build Notes

- **Concurrent Gradle builds poison the build cache:** never run two builds at once in the same
  workspace. If classes go missing from an APK, rebuild with `--no-build-cache`.
- **ObjectBox 6 beta:** incompatible with Gradle configuration cache
  (`org.gradle.configuration-cache=false`). After changing `@Entity` fields, rebuild once and commit
  the updated `data/index/impl/objectbox-models/default.json` (deleting any `.bak` file).
- **Library module test tasks:** Foundry library modules expose `testReleaseUnitTest` (not `testDebugUnitTest`).
- **Gradle plugin repo ordering:** keep `gradlePluginPortal()` before `mavenCentral()` in
  `settings.gradle.kts` `pluginManagement` to avoid HTTP 429 delays.
- **No `Android/data` or `Android/obb` access:** excluded by default during primary storage walks.
  Shared `Android/media` (WhatsApp, Telegram, Signal, etc.) is included automatically.
- **Near-duplicate guard:** same-template receipts/statements can embed near `0.98` cosine; combine
  cosine similarity with localized numbers/amounts/months before flagging near duplicates.
- **Embedder-dependent thresholds:** re-tune relevance cutoff, near-duplicate similarity, and
  Dossier clustering thresholds whenever the embedding model changes.
- **`windowSoftInputMode`:** must be set on `<activity>`, not `<application>`.
