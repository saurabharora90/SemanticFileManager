# Ship Docs: Pitfalls

Traps we already hit. Read before touching the agent, the build, or the device setup.

## Models and agent

- **Small on-device models need narrow tools.** One question → one tool. Nano struggles with
  multi-step plans, long context (two documents), and free-form structured output.
- **Let the agent pick the UI from a catalog**; keep guardrails generic. Question-specific rules
  don't scale.
- **A display tool should end the turn**, otherwise Nano keeps calling it until it hits
  `MAX_TURNS_EXCEEDED`.
- **Don't let the model write A2UI JSON.** Build A2UI in code from tool calls or pipeline JSON.
- **Version pin:** `genai-agent:1.0.0-alpha1` only works with `androidx.appfunctions:1.0.0-alpha13`
  (`AppFunctionName` moved packages in beta01). Revisit when a compatible `genai-agent` ships.
- **MediaPipe:** two embedders in one process crash natively (global lock added). Goes away with
  [TECH](TECH.md) §1.1.
- **ObjectBox 6.0.0-beta3:** experimental KSP processor, and not compatible with Gradle's
  configuration cache (disabled).
- **Concurrent Gradle builds can poison the build cache.** We shipped an APK missing a class.
  Fix: `--no-build-cache`. In CI: one build per workspace.
- **Thresholds** (relevance cutoff, duplicate and topic similarity) were tuned to a small synthetic document set
  on a weak embedder. Re-tune with EmbeddingGemma on real data.
- **Real-phone finding:** many "documents" users expect live in cloud apps (Adobe, Drive, Gmail)
  or in other apps' private storage. With no uploads and no cloud integrations, the product is
  clearly "files on this phone". Saving a file to the phone brings it in.

- **Nano streams raw function-call syntax** (`<ctrl42>call:searchDocuments{...}<ctrl43>`) as
  partial text before the FunctionCall event. Strip it at the boundary (`agent/ModelTextFilter.kt`).
- **Zero tools looks like a dumb model.** When tool discovery fails, Nano answers "I need more
  information" to everything. Check logcat for `Agent tools: [...]` and `input_token_count`
  (around 170 tokens means no tool schemas were sent).
- **`BACKGROUND_USE_BLOCKED` (30):** Nano refuses when our app isn't in the foreground, so it can't
  run in WorkManager or behind an AppFunction called by another app.
- **`REQUEST_TOO_LARGE` (12):** Nano's context fills with tool results within a few turns. Reset
  the session and retry once.
- **Firebase AI Logic "hybrid" is not an on-device agent:** its on-device path is single-turn text
  only, with no chat and no tools. Irrelevant now that cloud is out, but don't rediscover it.
- **Keyword rules to guess intent get brittle fast** (e.g. filtering dates by words in the
  question). Prefer giving the model the right narrow tool.

## A2UI

- **The Basic Catalog has no Table.** Tables are built from Column/Row/Text (or a custom component).
- **A Button's pill shape clips multi-line content.** Only put one-line content (a file name)
  inside a Button; keep card bodies as plain content.
- **Render once per turn.** Rendering on every tool event duplicated tables and left stray prose.

## Index and extraction

- **MediaPipe:** two TextEmbedders initialising in one process crash natively (SIGSEGV/SIGBUS).
  All calls are behind a process-wide lock.
- **Thresholds depend on the embedder.** With USE, unrelated documents score 0.35–0.55 cosine:
  - relevance cutoff 0.55
  - near duplicates: cosine ≥ 0.95 and matching numbers (same-template receipts embed around
    0.98)
  - topic clustering needs 0.75 (at 0.55 everything chains into one group)
- **PdfRenderer text extraction needs a text layer.** Scanned PDFs come back empty.
- **Dates:** a sentence can hold several dates ("begins Feb 1, 2027 and ends Jul 31, 2028"). Take
  the date right after the cue word.
- **"Where are my documents?"** Many files users expect (Adobe, Drive, Gmail, other apps' private
  `Android/data`) aren't readable on the device. Even All files access can't read
  `Android/data`.

## Build

- **Concurrent Gradle builds poisoned the build cache:** the APK shipped without `ShipDocsApp`
  (`ClassNotFoundException` at launch). `clean` doesn't fix it; build with `--no-build-cache`.
  Never run two builds in one workspace.
- **ObjectBox 6 beta:** not compatible with Gradle's configuration cache (disabled in
  `gradle.properties`). The first build after adding an entity can fail with an unresolved `*_`
  class; rebuild.
- **AppFunctions alpha13 vs beta01:** `app_metadata.xml` uses `appfn:description` (beta01 renamed
  it to `appfn:instructions`).
- **`windowSoftInputMode` on `<application>` is ignored.** It must be on the activity.

## Device and testing

- **`connectedDebugAndroidTest` uninstalls the app**, wiping the index and permissions. Use
  `adb install -r` + `am instrument` (see [TECH](TECH.md) §7).
- **All files access for dev:** `adb shell appops set <pkg> MANAGE_EXTERNAL_STORAGE allow`.
- **`cmd app_function` JSON:** wrap the whole command in double quotes and escape the JSON quotes,
  or the shell strips them.
- **Wireless adb fails on venue/guest Wi-Fi** (client isolation). Use USB or a phone hotspot.
- **Agent sandbox:** adb and LAN access need to run outside the coding agent's sandbox.
- **Driving the device while background agents install builds** kills the app mid-test.
  Coordinate installs.
