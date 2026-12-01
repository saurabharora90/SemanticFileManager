# Ship Docs: Status

Where things stand relative to the v1 plan in [PRODUCT](PRODUCT.md) and [TECH](TECH.md).

## Production repo (this repo)

- Has the beginnings of the core file manager (`:features:browser`), plus Metro DI, Foundry
  modules and Roborazzi.
- **No AI features ported yet.** The toolchain, SDK levels and permissions need the upgrades in
  [TECH](TECH.md) §4 first.

## Prototype (Oct 2026, not in this repo)

Everything below describes the prototype.

### Built

- Indexing: PDF/DOCX/TXT/MD from Documents, Download, WhatsApp and Telegram folders; incremental;
  background WorkManager job with a progress notification; up to 100 MB / 1000 pages per file.
- Semantic + keyword search with page citations; exact and near duplicate detection;
  undoable trash.
- Ask tab:
  - Gemini Nano agent with tools
  - agent-chosen display (fact / list / table) rendered as A2UI cards with tappable sources
  - duplicate cards with Trash/Undo
  - share-sheet hand-off
  - suggestion chips built from the user's files
  - New chat, plus recovery from context overflow
- Topics tab: Heads up (deadline extraction) with **Add to calendar**; documents grouped into
  topics.
- Nav drawer: index status, per-folder counts.

### Verified on device

- Pixel 11 Pro test device (Android 17) with a synthetic document set, and a Galaxy S25 personal phone
  (11 real documents).
- AppFunctions from an external caller (`cmd app_function`):
  - `listDocuments`, `searchDocuments`, `readDocument`, `findDuplicateDocuments`,
    `getUpcomingDates`, `shareDocument` all return correct results
  - the self-only tools are refused with "Execution denied"
- Background indexing completes (`Worker result SUCCESS`). Heads up and topics render; one-line
  answer for "When does my lease end?".

### Not verified

- Gemini calling our AppFunctions (private preview); out of scope for v1 anyway.
- The final build's full prompt set ("Anything coming up?", lease comparison, bills breakdown)
  after the display-tool change. The two-lease comparison did not produce a table on Nano.
- Add to calendar flow end to end; the 600-page PDF indexing time; keyboard/IME behaviour with
  the tab bar; in-app permission banner on a fresh install.

### Prototype vs v1 gaps

| Prototype | v1 target |
|---|---|
| Public AppFunctions | All `ACCESS_LEVEL_SELF` |
| MediaPipe USE embeddings (100-dim, telemetry dependency) | EmbeddingGemma on LiteRT |
| Basic Catalog cards built in code per tool | Custom catalog + agent-generated A2UI (Gemma, schema-constrained) |
| No auto-scan triggers, no insight notifications | MediaStore-triggered scan + insights pipeline |
| Has transitive `INTERNET` | No `INTERNET` permission |
| No file manager UI | Full file manager core |
| No device gating | Play targeting + runtime check |

### Debt (when porting)

- Make every AppFunction `ACCESS_LEVEL_SELF` (v1 has no external agents).
- Strip `INTERNET`, remove MediaPipe ([TECH](TECH.md) §1.1), audit the merged manifest.
- Re-enable and extend the tests skipped during the final push (presenter, display tools,
  suggestions, topics, share, calendar).
- Remove the remaining presentation band-aids. Keep only the catalog + generic guardrails.
- In-app permission flow for All files access and notifications (verify on a fresh install).
- Topics clustering quality (threshold and labels).
- `DocumentOpener.kt` / `DocumentFiles.kt`: consolidate the share and open helpers.
- Verify on device: 600-page PDF indexing time, keyboard/IME
  behaviour across the tab layout.
