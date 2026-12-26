# Ship Docs: Tech

How the product is built. For *what* and *why*, see [PRODUCT](PRODUCT.md). For traps, see
[PITFALLS](PITFALLS.md). For current progress, see [STATUS](STATUS.md).

## 1. Target architecture (v1)

```text
 ┌────────────────────────── all on the phone, no INTERNET permission ──────────────────────────┐
 │ Retrieval      EmbeddingGemma (LiteRT CompiledModel or ML Kit GenAI) --> ObjectBox HNSW     │
 │ LLM + A2UI     Gemma 4 E2B via LiteRT-LM (in-process) --> schema-constrained A2UI / JSON    │
 │                (Ask RAG, comparisons, key-term extraction, topic labels, smart rename,      │
 │                 and overnight enrichment while charging)                                    │
 └──────────────────────────────────────────────────────────────────────────────────────────────┘
       models delivered by Play AI packs (downloaded by the Play Store, not by the app)
```

### 1.1 Embeddings: EmbeddingGemma
- Target model: **EmbeddingGemma**, behind a clean `TextEmbedder` interface in `:data:embedding`.
- Two candidate runtimes to compare in the spike (§3):
  1. **LiteRT CompiledModel** (`.tflite` + SentencePiece tokenizer via Play AI pack): full control
     over chunk length, no AICore dependency, works on any GPU/NPU-capable Android 12+ device.
  2. **ML Kit GenAI Embeddings** (`com.google.mlkit:genai-embedding` via AICore): zero bundled
     weights/tokenizer, built-in `TaskConfig` and MRL dimension truncation, supports background
     indexing (subject to AICore device support and battery quota).
- Store `embedderSignature` and `embeddingDimension` alongside `indexVersion` in `IndexFingerprint`
  so vector-space drift automatically triggers a full re-index.

### 1.2 LLM pipelines: Gemma 4 E2B via LiteRT-LM
- `com.google.ai.edge.litertlm`, a `.litertlm` file (~2.6 GB for E2B), GPU or NPU build per SoC.
- Single on-device LLM runtime for Ask RAG, document comparisons, A2UI generation, topic labels,
  smart rename, and overnight enrichment.
- Runs **in our own process**, so it works both in the foreground and inside a WorkManager job
  (charging + idle) for overnight enrichment.
- No AppFunctions or `genai-agent` in v1 (see [ENHANCEMENTS](ENHANCEMENTS.md) for future external
  assistant opt-in).

### 1.3 Model delivery: Play AI packs
- Install-time or fast-follow packs for targeted devices. The app never downloads anything itself,
  so it needs no `INTERNET` permission.

## 2. Device support and Play compliance

- **SDK levels:** `minSdk 31` (Android 12+), `compileSdk 37`, `targetSdk 37`.
  - API 31 covers `MANAGE_EXTERNAL_STORAGE` (API 30), `MediaStore.getGeneration()` (API 30),
    `StorageManager.getManageSpaceActivityIntent()` (API 31), Material You dynamic color (API 31),
    and `PdfRendererPreV` (API 30-34; native `PdfRenderer.Page.getTextContents()` on API 35+).
- **Hardware gating:**
  - Play Console device targeting (RAM, SoC) so devices that cannot run Gemma 4 E2B cannot install.
  - A runtime capability check (model packs present, accelerator support) -> "unsupported device"
    screen. No cloud fallback.
- **Permissions:**
  - `MANAGE_EXTERNAL_STORAGE`: Play Console permission declaration (file manager) with a demo
    video.
  - `QUERY_ALL_PACKAGES` (for "other apps' space"): declaration as a file manager.
  - `POST_NOTIFICATIONS` (runtime on API 33+), `FOREGROUND_SERVICE_DATA_SYNC` (indexing worker).
    Mind Android 15+ dataSync daily limits and Android 16+ job quotas for long-running workers.
  - **No `INTERNET`:** strip it with `tools:node="remove"`, and audit the merged manifest and
    dependencies (WorkManager, ObjectBox, LiteRT) for any egress.
- **Data safety:** "No data collected, no data shared."
- **16 KB page-size alignment** for native libraries (LiteRT, LiteRT-LM, ObjectBox).

## 3. Spikes (before committing to the model stack)

1. **EmbeddingGemma backend (LiteRT vs ML Kit GenAI Embeddings):** tokenizer integration / AICore
   quota, latency per chunk, retrieval quality on the eval set and real devices.
2. **Gemma 4 E2B on LiteRT-LM:**
   - constrained or schema decoding support in LiteRT-LM
   - Ask RAG and two-lease comparison quality
   - time to first token and tokens/s on GPU and NPU
2a. **Model-generated A2UI (decides PRODUCT §3.6 target vs A2UI-lite fallback).** Gemma writes
   full A2UI messages against our catalog for a fixed eval set (fact, list, timeline, comparison,
   duplicates, storage savings, mixed answers). **Exit criteria for the target:**
   - >= 95% of responses pass `a2ui-engine` validation, after at most one self-correction round
   - the right component for the question in >= 90% of the eval set (human-graded)
   - first surface rendered in <= 2 s and the full answer in <= 5 s on the reference device
   - If any criterion fails, ship A2UI-lite (same catalog) and re-run this spike on new models.
3. **Background Gemma:** verify LiteRT-LM inference runs inside a WorkManager job (charging + idle)
   without being killed or throttled.
4. **Memory:** peak RAM with Gemma 4 E2B, EmbeddingGemma, and ObjectBox loaded. Sets the RAM floor.
5. **Play AI packs:** size limits, install-time vs fast-follow, device targeting for SoC-specific
   NPU builds.
6. **Egress audit:** merged manifest without `INTERNET`; verify zero network calls across all
   dependencies.

## 4. Codebase and module architecture

See `AGENTS.MD` for full layering rules, DI, dispatchers, and testing conventions:
- **Toolchain:** AGP 9.5.3, Gradle 9.9.4, Kotlin 2.5.0, Metro DI 1.6.1, Slack Foundry 0.37.5,
  Roborazzi, Spotless, Detekt, Android Lint, Dependency Guard.
- **CI** (`.github/workflows/ci.yml`): `spotlessCheck lintDebug ciDetekt dependencyGuard`,
  `assembleDebug`, `testDebugUnitTest testReleaseUnitTest`, `globalCiVerifyRoborazzi`.
- **Module layering (`:app --> :features:* --> :data:* --> :libs:*`):**
  - `:libs:base`: coroutine dispatchers and qualifiers
  - `:libs:model`: pure domain models (zero Android/DB/ML dependencies)
  - `:libs:extract`: PDF (`PdfRenderer` / `PdfRendererPreV`), DOCX, TXT/MD extractors and chunker
  - `:libs:theme`: Material 3 theme
  - `:libs:a2ui-catalog`: custom A2UI Compose components and validation
  - `:libs:testing:screenshot`: Roborazzi test rules
  - `:data:files`: scan roots (`Documents/`, `Download/`, WhatsApp/Telegram), file ops, SHA-256,
    undoable trash
  - `:data:embedding`: `TextEmbedder` contract, on-device implementation, deterministic test fake
  - `:data:index`: ObjectBox HNSW, `DocumentIndexer`, hybrid search, duplicates, dates, insights,
    topics
  - `:data:llm`: Gemma 4 E2B (LiteRT-LM) pipelines
  - `:features:browser`, `:features:ask`, `:features:insights`, `:features:topics`
  - `:app`: Metro `AppGraph`, Navigation 3, WorkManager wiring, permission and device-gating flows

## 5. Dev and device commands

```bash
./gradlew assembleDebug --no-build-cache           # never run two builds at once (see PITFALLS)
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell appops set <applicationId> MANAGE_EXTERNAL_STORAGE allow
adb -s <serial> shell pm grant <applicationId> android.permission.POST_NOTIFICATIONS
# Instrumented tests WITHOUT uninstalling the app (connectedAndroidTest uninstalls it):
adb install -r <androidTest apk> && adb shell am instrument -w -e class <TestClass> <applicationId>.test/androidx.test.runner.AndroidJUnitRunner
```

- **Eval set:** a versioned set of realistic test documents with ground truth (facts with page
  citations, duplicate pairs and non-duplicates, deadlines, comparison tables, prompts with
  expected answers, plus a ~600-page PDF for large-document testing).
- **Dev tooling:** Google's `android` CLI (`android docs`, `android preview`, `android layout`,
  `android screen capture`).
