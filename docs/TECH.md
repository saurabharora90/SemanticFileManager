# Technical Architecture

How the product is built. For *what* and *why*, see [PRODUCT](PRODUCT.md). For UX and surfaces,
see [DESIGN](DESIGN.md). For implementation snippets, see [RECIPES](RECIPES.md).

---

## 1. Target Architecture (Two-Tier, 100% On-Device)

Decoupling fast deterministic features from the heavy LLM keeps daily UX under 100 ms and allows
core V1 capabilities (File Manager, OCR, Hybrid Search, Share Clean, Deadlines, Duplicates,
Living Dossiers) to run smoothly across Android 12+ devices, while Gemma 4 E2B elevates Ask RAG,
A2UI cards, comparisons, and overnight enrichment on capable hardware.

```text
┌─────────────────────────── all on-device, zero INTERNET permission ───────────────────────────┐
│ Tier 1 — Fast & Deterministic (<100 ms, all Android 12+ devices)                              │
│   Extraction   PdfRenderer / PdfRendererPreV + DOCX XML + Bundled Offline OCR (screenshots    │
│                & scanned PDFs, filtered by lightweight doc/screenshot classifier)             │
│   Share Clean  OCR bounding boxes + regex/checksum PII detector + Canvas/PdfDocument flattener│
│   Retrieval    EmbeddingGemma (LiteRT CompiledModel or ML Kit GenAI) ─► ObjectBox HNSW + BM25 │
│   Insights     SHA-256 + dHash + cosine duplicates, deterministic deadlines, Dossier clusters │
├───────────────────────────────────────────────────────────────────────────────────────────────┤
│ Tier 2 — On-Device LLM (capable high-RAM devices, via Play AI packs)                          │
│   LLM + A2UI   Gemma 4 E2B via LiteRT-LM (in-process) ─► schema-constrained A2UI / JSON       │
│                (Ask RAG, interactive cards, overnight Dossier labeling, comparisons, diffs)   │
└───────────────────────────────────────────────────────────────────────────────────────────────┘
      models delivered via Play AI / Asset packs (downloaded by Play Store, never by the app)
```

### 1.1 Text Extraction & Offline OCR
- **Text-layer documents:** PDF via `PdfRenderer` (API 35+) / `PdfRendererPreV` (API 31–34), DOCX
  via `ZipInputStream` + `XmlPullParser`, plus TXT/MD.
- **Screenshots & Scanned PDFs (OCR):** **Bundled** ML Kit Text Recognition (Latin model bundled
  offline, ~4–5 MB, ~80–250 ms per page/screenshot) returning both text and word/line bounding
  boxes (`Rect`).
  - Screenshots (`Screenshots/` folders) are OCR'd directly.
  - Camera photos are gated by a fast document-vs-photo classifier/heuristic (~15–30 ms, charging
    only) so selfies and landscapes are skipped.
  - Scanned PDFs (empty text layer) fall back to rendering page bitmaps via `PdfRenderer` + OCR.

### 1.2 Share Clean (Offline Redaction & Flattening)
- **Entity detection:** Combines OCR word/line `Rect`s with deterministic regex + checksum
  validators (SSN, Luhn credit cards, phone, email, routing/account numbers, addresses) to map
  sensitive spans to page bounding boxes (<20 ms). Manual tap/drag boxes cover signatures/faces.
- **Permanent flattening:** Renders each page `Bitmap` onto an Android `Canvas`, paints opaque
  black rectangles directly over pixels, draws optional diagonal watermark text, and exports either
  a fresh PNG/JPEG (zero EXIF metadata) or a fresh `android.graphics.pdf.PdfDocument` (rasterized
  pages with zero hidden text layer or PDF annotations).

### 1.3 Embeddings & Living Dossiers
- **Target model:** `EmbeddingGemma` behind `TextEmbedder` in `:data:embedding`.
  - Spike candidates (§4): **LiteRT CompiledModel** (`.tflite` + SentencePiece via Play pack) vs.
    **ML Kit GenAI Embeddings** (`com.google.mlkit:genai-embedding` via AICore).
- **Vector store:** ObjectBox HNSW (`COSINE`) + BM25 hybrid ranking. Store `embedderSignature`,
  `embeddingDimension`, and `indexVersion` in `IndexFingerprint` so vector-space changes trigger a
  clean re-index.
- **Living Dossiers:** Pure Kotlin clustering (agglomerative/HDBSCAN) over `EmbeddingGemma`
  vectors (<200 ms) with deterministic category fallbacks; Gemma 4 E2B refines human-readable
  Dossier names overnight while charging.

### 1.4 On-Device LLM: Gemma 4 E2B via LiteRT-LM
- `com.google.ai.edge.litertlm`, `.litertlm` (~2.6 GB for E2B), GPU/NPU build per SoC delivered
  via Play AI packs (install-time or fast-follow — the app itself never downloads anything).
- Runs **in-process**, enabling both foreground Ask RAG / A2UI and overnight `WorkManager`
  enrichment (charging + idle).
- **A2UI target vs. fallback:** Target is schema-constrained model-generated A2UI against our
  custom Material 3 catalog. If the spike (§4) misses exit criteria, ship *A2UI-lite* (model emits
  component names + props; app assembles surface messages) using the exact same renderer.

---

## 2. Device Support & Play Compliance

- **SDK levels:** `minSdk 31` (Android 12+), `compileSdk 37`, `targetSdk 37`.
  - API 31 covers `MANAGE_EXTERNAL_STORAGE`, `MediaStore.getGeneration()`,
    `StorageManager.getManageSpaceActivityIntent()`, Material You dynamic color, and
    `PdfRendererPreV` (with SDK extension check on API 31–34; native `PdfRenderer` text APIs on
    API 35+).
- **Graceful device tiering:**
  - Runtime capability check (RAM, accelerator, Play AI pack availability) enables Tier 2 (Gemma
    4 E2B Ask/enrichment) on capable hardware while keeping Tier 1 (File Manager, OCR, Hybrid
    Search, Share Clean, Insights, Dossiers) fast on broader Android 12+ devices.
- **Permissions:**
  - `MANAGE_EXTERNAL_STORAGE`: Play Console file-manager declaration + demo video.
  - `QUERY_ALL_PACKAGES`: file-manager storage breakdown ("other apps' space").
  - `POST_NOTIFICATIONS` (runtime API 33+), `FOREGROUND_SERVICE_DATA_SYNC` (indexing worker;
    respect Android 15+ `dataSync` daily limits and Android 16+ job quotas).
  - **No `INTERNET`:** strip with `tools:node="remove"`, verify merged manifest and zero egress
    across all dependencies (including ML Kit, WorkManager, ObjectBox, LiteRT).
- **Data safety:** *"No data collected, no data shared."*
- **16 KB page-size alignment** for all native libraries (LiteRT, LiteRT-LM, ObjectBox, ML Kit).

---

## 3. Codebase & Module Architecture

See [AGENTS.MD](../AGENTS.MD) for full DI (Metro), dispatcher injection, Foundry, and Roborazzi
testing rules.

- **Toolchain:** AGP 9.5.3, Gradle 9.9.4, Kotlin 2.5.0, Metro DI 1.6.1, Slack Foundry 0.37.5,
  Roborazzi, Spotless, Detekt, Android Lint, Dependency Guard.
- **CI** (`.github/workflows/ci.yml`): `spotlessCheck lintDebug ciDetekt dependencyGuard`,
  `assembleDebug`, `testDebugUnitTest testReleaseUnitTest`, `globalCiVerifyRoborazzi`.
- **Strict layering (`:app --> :features:* --> :data:* --> :libs:*`):**
  - `:libs:base`: coroutine dispatchers and DI qualifiers.
  - `:libs:model`: pure domain models (zero Android, DB, or ML dependencies).
  - `:libs:extract`: PDF (`PdfRenderer`/`PdfRendererPreV`), DOCX, TXT/MD, bundled offline OCR, and
    chunker.
  - `:libs:redact`: PII entity detector (`Rect` mapping) and `Canvas`/`PdfDocument` Share Clean
    flattener + watermarker.
  - `:libs:theme`: Material 3 theme and design tokens.
  - `:libs:a2ui-catalog`: shared Material 3 / A2UI Compose components and validation.
  - `:libs:testing:screenshot`: Roborazzi screenshot test rules.
  - `:data:files`: scan roots (`Documents/`, `Download/`, `Screenshots/`, WhatsApp/Telegram), file
    ops, SHA-256 / `dHash`, undoable trash, `FileProvider` helpers.
  - `:data:embedding`: `TextEmbedder` contract, on-device implementation, deterministic test fake.
  - `:data:index`: ObjectBox HNSW, `DocumentIndexer` (pure suspending/Flow, no WorkManager),
    hybrid search, duplicates, deterministic deadlines, `InsightRepository`, `DossierRepository`.
  - `:data:llm`: Gemma 4 E2B (LiteRT-LM) pipelines (Ask RAG, A2UI generation, overnight Dossier
    labeling, comparisons/diffs).
  - `:features:now`, `:features:files`, `:features:ask`, `:features:shareclean` (feature UIs &
    ViewModels; never depend on sibling `:features:*` modules).
  - `:app`: Metro `AppGraph`, Navigation 3 (2-tab + floating Command Bar shell), WorkManager
    wiring (`IndexWorker`, `MediaStore` content-URI triggers, daily jobs), notifications & deep
    links, permission and capability flows.

---

## 4. Technical Spikes (Before Locking Model Stack)

1. **Bundled Offline OCR + Share Clean:** verify bundled ML Kit Text Recognition latency, APK/pack
   size, zero network calls (merged manifest + egress check), and `PdfDocument` flattening memory
   on multi-page PDFs.
2. **EmbeddingGemma backend (LiteRT vs. ML Kit GenAI Embeddings):** tokenizer integration / AICore
   quota, latency per chunk, retrieval quality on the eval set.
3. **Gemma 4 E2B on LiteRT-LM:** constrained/schema decoding, Ask RAG quality, TTFT & tokens/s on
   GPU/NPU, peak RAM with EmbeddingGemma + ObjectBox loaded, and WorkManager charging+idle
   background execution.
4. **Model-generated A2UI vs. A2UI-lite:** eval set exit criteria — ≥ 95% pass `a2ui-engine`
   validation (≤ 1 self-correction), ≥ 90% right component choice, first surface ≤ 2 s, full answer
   ≤ 5 s. Fall back to A2UI-lite (same catalog) if any criterion fails.
5. **Play AI / Asset packs:** size limits, install-time vs. fast-follow delivery, SoC targeting.
6. **Egress audit:** merged manifest without `INTERNET`; verify zero outbound traffic across all
   dependencies.

---

## 5. Dev & Device Commands

```bash
./gradlew assembleDebug --no-build-cache           # never run two builds concurrently
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell appops set <applicationId> MANAGE_EXTERNAL_STORAGE allow
adb -s <serial> shell pm grant <applicationId> android.permission.POST_NOTIFICATIONS
# Instrumented tests WITHOUT uninstalling the app (connectedAndroidTest uninstalls it):
adb install -r <androidTest apk> && adb shell am instrument -w -e class <TestClass> <applicationId>.test/androidx.test.runner.AndroidJUnitRunner
```

---

## 6. Key Gotchas & Build Notes

- **Concurrent Gradle builds poison the build cache:** never run two builds at once in the same
  workspace. If classes go missing from an APK, rebuild with `--no-build-cache`.
- **ObjectBox 6 beta:** incompatible with Gradle configuration cache
  (`org.gradle.configuration-cache=false`). The first build after adding an `@Entity` can fail
  with an unresolved `*_` class; rebuild once.
- **`connectedDebugAndroidTest` uninstalls the app**, wiping the local index and permissions. Use
  `adb install -r` + `am instrument` instead.
- **`PdfRendererPreV` on API 31–34:** check
  `SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13` before instantiating.
- **No `Android/data` access:** even `MANAGE_EXTERNAL_STORAGE` cannot read other apps' private
  `Android/data` directories or cloud-only files (Drive/Gmail). Shared `Android/media` (WhatsApp,
  Telegram) *is* accessible.
- **Near-duplicate guard:** same-template receipts/statements can embed at ~0.98 cosine
  similarity. Combine cosine similarity with matching numbers/amounts/dates before flagging near
  duplicates.
- **Embedder-dependent thresholds:** re-tune relevance cutoff, near-duplicate similarity, and
  Dossier clustering thresholds whenever the embedding model changes.
- **A2UI constraints:** Basic Catalog has no Table (use custom catalog component); Button pill
  shape clips multi-line content (keep Button labels to one line); render once per turn and keep
  validation guardrails generic.
- **`windowSoftInputMode`:** must be set on `<activity>`, not `<application>`.
