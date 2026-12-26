# Ship Docs: Pitfalls

Known traps across models, A2UI, indexing, builds, and device testing.

## Models and UI

- **Keep A2UI guardrails generic:** reject invalid components and report validation errors back
  (never guess), and present once per turn. Avoid question-specific heuristics.
- **The A2UI Basic Catalog has no Table:** build tables with a custom catalog component (or
  Column/Row/Text).
- **A Button's pill shape clips multi-line content:** only put one-line content (a file name)
  inside a Button; keep card bodies as plain content.
- **Render once per turn:** rendering incrementally on every intermediate step duplicates cards
  and leaves stray prose.
- **Thresholds depend on the embedder:** re-tune relevance cutoff, near-duplicate similarity, and
  topic clustering thresholds on real data whenever the embedding model changes.
- **Near-duplicate guard:** same-template receipts can embed very close together (~0.98 cosine).
  Combine cosine similarity with matching numbers/amounts before flagging near duplicates.

## Index and extraction

- **PdfRenderer text extraction needs a text layer:** scanned PDFs come back empty (no OCR in v1).
- **PdfRendererPreV on API 31-34:** check `SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13`
  before instantiating `PdfRendererPreV` on Android 12-14.
- **Dates:** a sentence can hold several dates ("begins Feb 1, 2027 and ends Jul 31, 2028"). Take
  the date right after the cue word.
- **"Where are my documents?":** files that live only in cloud apps (Drive, Gmail, Adobe) or other
  apps' private `Android/data` directories are not readable on the device. Even All files access
  cannot read `Android/data`.

## Build

- **Concurrent Gradle builds can poison the build cache:** never run two builds in one workspace.
  If classes go missing from an APK, rebuild with `--no-build-cache`.
- **ObjectBox 6 beta:** not compatible with Gradle's configuration cache (`org.gradle.configuration-cache=false`).
  The first build after adding an entity can fail with an unresolved `*_` class; rebuild once.
- **`windowSoftInputMode` on `<application>` is ignored:** it must be set on the `<activity>`.

## Device and testing

- **`connectedDebugAndroidTest` uninstalls the app**, wiping the index and permissions. Use
  `adb install -r` + `am instrument` (see [TECH](TECH.md) §5).
- **All files access for dev:** `adb shell appops set <pkg> MANAGE_EXTERNAL_STORAGE allow`.
- **Wireless adb fails on guest Wi-Fi** (client isolation). Use USB or a phone hotspot.
