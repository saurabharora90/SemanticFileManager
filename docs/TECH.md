# Ship Docs: Tech

How the product is built. For *what* and *why*, see [PRODUCT](PRODUCT.md). For traps, see
[PITFALLS](PITFALLS.md). For what is built and verified today, see [STATUS](STATUS.md).

## 1. Target architecture (v1)

```
 ┌──────────────────────────── all on the phone, no INTERNET permission ─────────────────────────┐
 │ Retrieval   EmbeddingGemma (LiteRT CompiledModel) ──► ObjectBox HNSW index                    │
 │ Chat        Gemini Nano (AICore) via ML Kit Agent API ──► self-only AppFunctions tools        │
 │ UI + pipelines  Gemma 4 E2B via LiteRT-LM ──► A2UI messages (schema-constrained) ──► validate │
 │             (comparisons, key-term extraction, topic labels, rename, overnight enrichment)    │
 └────────────────────────────────────────────────────────────────────────────────────────────────┘
       models delivered by Play AI packs (downloaded by the Play Store, not by the app)
```

### 1.1 Embeddings: EmbeddingGemma on LiteRT
- Replaces Universal Sentence Encoder (100 dimensions, weak quality) **and removes MediaPipe**,
  whose `tasks-core` pulls in Google's `datatransport` usage telemetry.
- `.tflite` on the LiteRT CompiledModel API (GPU, or NPU on supported SoCs).
- **We bring the tokenizer** (SentencePiece): LiteRT runs raw tensors.
- Gemma license acceptance is needed to get the weights. New vector dimensions mean a full
  re-index (bump `INDEX_VERSION` and the HNSW dimensions).

### 1.2 Chat: Gemini Nano
- A shared system model: nothing to download, fast, native agent loop with tools.
- Keep Nano's jobs small: one question → one narrow tool → one display tool.

### 1.3 Pipelines: Gemma 4 E2B via LiteRT-LM
- `com.google.ai.edge.litertlm`, a `.litertlm` file (about 2.6 GB for E2B), GPU or NPU build per
  SoC.
- **No tool calling needed.** The app orchestrates and Gemma only produces structured output.
- Runs in **our own process**, so it should work inside a WorkManager job (charging + idle) for
  overnight enrichment, unlike Nano. *To verify.*

### 1.4 Model delivery: Play AI packs
- Install-time or fast-follow packs for the premium target devices. The app never downloads
  anything itself, so it needs no `INTERNET` permission.

## 2. Device support and Play compliance

- **Target:** premium devices only. Android 16+ (minSdk 36), AICore with Gemini Nano, high RAM,
  GPU or NPU capable of Gemma 4 E2B. Exact thresholds come from the spikes (§3).
- **Gating:**
  - Play Console device targeting (RAM, SoC, SDK) so unsupported devices can't install.
  - A runtime capability check (AICore/Nano status, model packs present) → "unsupported device"
    screen. No degraded mode.
- **Permissions:**
  - `MANAGE_EXTERNAL_STORAGE`: Play Console permission declaration (file manager) with a demo
    video.
  - `QUERY_ALL_PACKAGES` (for "other apps' space"): declaration as a file manager.
  - `POST_NOTIFICATIONS` (runtime), `FOREGROUND_SERVICE_DATA_SYNC` (indexing worker). Mind the
    Android 15+ dataSync daily limit and the Android 16+ job quota for long-running workers.
  - **No `INTERNET`:** strip it with `tools:node="remove"`, and audit the merged manifest and
    dependencies (ML Kit, WorkManager, ObjectBox) for any egress.
- **Data safety:** "No data collected, no data shared."
- 16 KB page-size alignment for native libraries (LiteRT, LiteRT-LM, ObjectBox).

## 3. Spikes (before committing to the model stack)

1. **EmbeddingGemma on LiteRT:** tokenizer integration, latency per chunk, retrieval quality vs
   USE on the eval set and a real phone.
2. **Gemma 4 E2B on LiteRT-LM:**
   - constrained or schema decoding support in LiteRT-LM
   - comparison quality on the two leases
   - time to first token and tokens/s on GPU and NPU
2a. **Agent-generated A2UI (decides PRODUCT §3.6 target vs fallback).** Gemma writes full A2UI
   messages against our catalog for a fixed eval set (fact, list, timeline, comparison,
   duplicates, storage savings, mixed answers). **Exit criteria for the target:**
   - ≥ 95% of responses pass `a2ui-engine` validation, after at most one self-correction round
   - the right component for the question in ≥ 90% of the eval set (human-graded)
   - first surface rendered in ≤ 2 s and the full answer in ≤ 5 s on the reference device
   - If any criterion fails, ship A2UI-lite (same catalog) and re-run this spike on new models.
3. **Background Gemma:** does a LiteRT-LM inference run inside a WorkManager job (charging +
   idle) without being killed or throttled?
4. **Memory:** peak RAM with Nano, Gemma, and the index loaded. This sets the device floor.
5. **Play AI packs:** size limits, install-time vs fast-follow, device targeting for SoC-specific
   NPU builds.
6. **Egress audit:** merged manifest without `INTERNET`; confirm ML Kit GenAI and AICore still
   work (Nano runs in a system service).

## 4. Production codebase (this repo)

- **Modules:** `:app`, `:features:browser` (FileRepository, BrowserScreen: the start of the core
  file manager), `:libs:base` (dispatchers, qualifiers), `:libs:theme`, `:libs:testing:screenshot`.
- **Conventions (see `AGENTS.MD`):**
  - Metro DI (no Dagger/Hilt), with dispatchers injected through `@WithDispatcherType`
  - modules configured with Slack Foundry
  - Roborazzi screenshot tests
  - Spotless + detekt + lint
- **CI** (`.github/workflows/ci.yml`): `spotlessCheck lintDebug ciDetekt`, `assembleDebug`,
  `testDebugUnitTest`, `globalCiVerifyRoborazzi`.
- **Toolchain gap vs the plan:**

  | | Today | Needed |
  |---|---|---|
  | AGP / Gradle | 8.13.2 / 8.13 | ≥ 9.1 / ≥ 9.3.1 (`material3-a2ui` pulls Compose 1.13 alphas) |
  | compileSdk | 36 | 37 (AppFunctions) |
  | minSdk / targetSdk | 28 / 36 | 36 (premium-only) / 37 |
  | Manifest | `INTERNET`, `READ/WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_*` | No `INTERNET`; `MANAGE_EXTERNAL_STORAGE` |

  **Risk:** AGP 9 enables built-in Kotlin. Verify that Slack Foundry and Metro support it before
  upgrading (use the `agp-9-upgrade` Android skill).

### 4.1 Porting the prototype
Port behaviour and lessons, not files. Map the prototype onto the production conventions:

| Prototype | Production |
|---|---|
| `AppContainer` manual DI | Metro graph (`app/.../di/AppGraph.kt`) |
| Hardcoded `Dispatchers.IO` | Injected `@WithDispatcherType(DispatcherType.IO)` |
| Single module | Feature and lib modules (proposal below) |
| `connectedAndroidTest`-style device tests | Keep JVM tests with a real ObjectBox; add Roborazzi for every catalog component |

Module structure (see `AGENTS.MD` for dependency rules):
- `:libs:model`: pure domain models (zero Android/DB/ML dependencies)
- `:libs:extract`: PDF/DOCX/TXT extractors and chunker
- `:libs:a2ui-catalog`: custom components and validation
- `:data:files`: scan roots, file ops, hashing, undoable trash
- `:data:embedding`: `TextEmbedder` contract, on-device implementation, test fake
- `:data:index`: ObjectBox HNSW, `DocumentIndexer`, hybrid search, duplicates, dates, insights, topics
- `:data:llm`: Gemma 4 E2B (LiteRT-LM) pipelines
- `:features:browser`, `:features:ask`, `:features:insights`, `:features:topics`
- `:app`: Metro `AppGraph`, AppFunctions service, WorkManager wiring

## 5. Prototype design (Oct 2026, not in this repo)

How the prototype was structured: a single-module app, package `dev.shiphappens.docs`, Kotlin +
Jetpack Compose. The code isn't kept; the working setups are in [RECIPES](RECIPES.md).

```
ShipDocsApp.kt        Application + AppContainer (manual DI: ObjectBox store, embedder, index)
MainActivity.kt       Bottom nav: Topics | Ask
DocumentFiles.kt      FileProvider URI + share intent helpers
extract/              Text extraction: PDF (PdfRenderer.getTextContents, page ranges), DOCX (zip+XML), TXT/MD
index/                Semantic index
  OnDeviceDocumentIndex  scan roots, incremental (size/mtime → sha256), batched PDF extraction,
                         hybrid search (0.7 cosine + 0.3 BM25), exact/near duplicates, trash/restore,
                         upcoming dates, topics
  VectorStore / *Entity  ObjectBox entities with HNSW cosine indexes (100-dim today)
  MediaPipeEmbedder      Universal Sentence Encoder via MediaPipe (to be replaced by EmbeddingGemma)
  Chunker, KeywordScorer (BM25), DateFacts (deadline extraction), Topics (clustering), UnionFind
tools/                AppFunctions service (KSP-generated DocumentToolsService)
  DocumentAppFunctions   search/read/list/duplicates/upcoming dates/share + self-only
                         showFact/showList/showTable/trashDocument
agent/                Agent ↔ UI glue: tool payload parsing, A2UI message builders, display rules,
                      confirmation wrapper for trash, model text filter, suggestions
ui/chat/              Ask tab: ChatViewModel (ML Kit Agent session, end-of-turn presenter), ChatScreen, drawer
ui/topics/            Topics tab: Heads up (+ Add to calendar) and topic groups
work/                 IndexWorker (long-running WorkManager job, dataSync FGS) + IndexScheduler
```

- **Scan roots:** `Documents/`, `Download/`, WhatsApp Documents, Telegram Documents (relative to
  `/sdcard`). Document ids are paths relative to `/sdcard`.
- **Agent:** ML Kit GenAI Agent API (Gemini Nano). Tools come from our own AppFunctions through
  `AppFunctionAgentTools.discover`; `trashDocument` is wrapped in a human-confirmation tool.
- **Presentation:** tool events are recorded during a turn and presented once at the end. The
  agent's display tool (`showFact`/`showList`/`showTable`) wins and ends the turn; the A2UI
  surfaces are built in code (`agent/A2uiMessages.kt`).
- **Tests:** JVM tests (real ObjectBox via `objectbox-macos`, deterministic hashing embedder; no
  mocks) in `app/src/test`; instrumented tests in `app/src/androidTest`.

## 6. Prototype versions and pins

| Library | Version | Note |
|---|---|---|
| AGP / Gradle | 9.1.1 / 9.3.1 | Compose 1.13 alphas (pulled by `material3-a2ui`) need AGP ≥ 9.1 |
| Kotlin / KSP | 2.3.20 / 2.3.12 | AGP 9 built-in Kotlin, no kapt |
| compileSdk / targetSdk / minSdk | 37 / 37 / 36 | AppFunctions need Android 16+ |
| `androidx.appfunctions` | **1.0.0-alpha13 (pinned)** | `genai-agent:1.0.0-alpha1` breaks on beta01, see PITFALLS |
| `com.google.mlkit:genai-agent` | 1.0.0-alpha1 | Gemini Nano agent |
| `androidx.a2ui.compose` / `material3-a2ui` | 1.0.0-alpha02 | A2UI v0.9.1 |
| ObjectBox | 6.0.0-beta3 | Experimental KSP processor; configuration cache off |
| MediaPipe `tasks-text` | 1.2.0 | To be removed (telemetry, see PRODUCT §0) |
| WorkManager | 2.12.0 | |
| ABI | arm64-v8a only | |

## 7. Dev and device commands

```bash
./gradlew assembleDebug --no-build-cache           # never run two builds at once (see PITFALLS)
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell appops set <applicationId> MANAGE_EXTERNAL_STORAGE allow
adb -s <serial> shell pm grant <applicationId> android.permission.POST_NOTIFICATIONS
# Instrumented tests WITHOUT uninstalling the app (connectedAndroidTest uninstalls it):
adb install -r <androidTest apk> && adb shell am instrument -w -e class <TestClass> <applicationId>.test/androidx.test.runner.AndroidJUnitRunner
# Call an AppFunction like an external caller (note the quoting):
adb shell "cmd app_function execute-app-function --package <applicationId> \
  --function '<EntryPointClass FQN>#searchDocuments' \
  --parameters '{\"query\":\"monthly rent\"}' --brief-yaml --timeout-duration 120"
```

- **Eval set (to build in Phase 0.5):** a versioned set of realistic test documents with ground
  truth (facts with page citations, duplicate pairs and non-duplicates, deadlines, comparison
  tables, prompts with expected answers). It backs the retrieval, duplicate and A2UI spikes and
  regression tests, and includes a ~600-page PDF for large-document testing.
- **Dev tooling:** the Android CLI (`android docs`, `android layout`, `android screen capture`)
  plus the `appfunctions`, `mlkit-agent-api`, `litert-lm`, `agp-9-upgrade` and `android-cli` agent
  skills.
