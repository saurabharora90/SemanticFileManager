# Design & UX Architecture

> Calm, tactile, Material 3 Expressive design for a 2027 Android file manager, engineered so V1
> feels complete and effortless, and V2 to V4 features slot in with **zero tab bloat**.

Docs: [PRODUCT](PRODUCT.md) (what & why) · **DESIGN** (UX & surfaces) · [TECH](TECH.md) (architecture & gotchas) · [RECIPES](RECIPES.md) (implementation notes).

---

## 1. Design Principles

1. **Calm over noisy.** A file manager shouldn't feel like a dashboard of anxiety or a wall of AI
   chat bubbles. Surface only what is timely, actionable, and verifiable.
2. **Progressive speed.** Never block the user on a 3-second LLM call when a 50 ms answer exists.
   Every search or tap gives instant visual feedback first and enriches gracefully.
3. **Clear on-device privacy.** Make document privacy tangible in the UI: users should clearly see
   that files, OCR text, and the local index never leave the device (and cloud backup is disabled),
   without over-claiming zero network permission.
4. **Safe by default.** Destructive actions are always in-app, explained in plain language, and
   100% undoable via 30-day Trash.
5. **Global & intentional theme.** The app uses an intentional light-only Material 3 Expressive
   theme (`SystemBarStyle.light`) with `android:supportsRtl="true"`, Unicode-safe labels, and
   multi-script OCR messaging.

---

## 2. The Permanent 2-Tab + 1-Bar Shell

Rather than adding new bottom-nav tabs as features grow (Folders, Topics, Ask, Insights, Vault),
the entire app lives inside **two primary destinations** plus **one persistent floating Command Bar**:

```text
+---------------------------------------------+
|  [ Context Header ]              [Settings] |
|                                             |
|   Active Surface: "Now"  OR  "Files"        |
|                                             |
|                                             |
| +-------------------+ +-------------------+ |
| | [ Now ] [ Files ] | | Search / Ask  [*] | |  <-- Single-Row Floating Dock
| +-------------------+ +-------------------+ |
+---------------------------------------------+
```

This shell stays constant from V1 through V4. Every future capability extends one of these three
surfaces cleanly.

On scroll down across `Now` or `Files`, the floating dock collapses with Material 3 Expressive
spring motion (`MaterialTheme.motionScheme`) into two `56.dp` corner circles: the active tab's
icon circle on the start edge (tap to re-expand without reselecting) and a two-tone Search +
Sparkle icon circle on the end edge (tap to open Search / Ask). Scrolling up re-expands the full
dock, while the center gap stays open with no scrim so content and touch input pass through.
Touch exploration (TalkBack) keeps the dock expanded.

---

## 3. Surface Breakdown (and How Features Scale V1 -> V4)

### 3.1 `Now`: The Living Feed
*Purpose: Answer "What needs my attention right now?" in under 5 seconds.*

- **V1 layout (top to bottom):**
  1. **Heads-Up Cards** (driven by the unified Insight Store):
     - **Upcoming Deadlines (`Timeline`):** Locale-aware chronological dates with a 1-tap
       `Add to calendar` chip and clickable source file pill.
     - **Storage & Duplicates (`StorageSavingsCard` / `DuplicateGroup`):** Reclaimable MB, real
       large/stale file count, keep-best default, and 1-tap `Move others to Trash` (with Undo snackbar).
  2. **Pinned Collections Strip:** Horizontal scroll of top/pinned Collections named dynamically
     from each cluster's contents via c-TF-IDF (or user-renamed labels) showing file count + alert dot.
  3. **Indexing Waiting State & Ready-to-Search Activation:** While scanning or indexing runs with no
     insights or Collections yet, `Now` shows the indexing status card and a waiting card
     foreshadowing on-device Search (with notification status or an enable hook, plus a nudge to
     explore `Files`). Once indexing completes with searchable files and before the user's first
     search (or dismissal), `Now` replaces the idle status card with a **Ready to search** card
     showing searchable file counts and personalized 1-tap query chips (full hero when empty,
     compact horizontal strip when deadlines are present), and softly spotlights the bottom
     `Search / Ask` pill with a one-time `"Tap anytime to search"` callout. Background completion
     notifications use Search-forward copy and are suppressed while the app is in the foreground.

### 3.2 `Files`: The Power File Manager (Lens-Based)
*Purpose: Fast, full-control browsing and file operations across primary shared storage.*

Instead of extra bottom tabs, `Files` uses a **horizontal Lens Chip Bar** directly beneath the top
header (which collapses smoothly on scroll via an `enterAlways` nested scroll header, keeping the
navigation strip pinned):
- **V1 Lenses:**
  - `Folders`: Full primary storage hierarchy (skipping `Android/data`, `Android/obb`, and hidden dot-prefixed entries). Shows a scrollable **Internal storage** summary card (`free`, `used of total`, progress bar) at root and a full-width sliding breadcrumb pill with a pinned home button and edge fade masks. Drilling into any subfolder enters **Subfolder focus mode**: the Lens chips and bottom dock hide in favor of a compact `[<-] [Folder Name] [View | Sort]` bar plus the breadcrumb pill. List rows sit in tighter, grouped Material 3 Expressive segmented containers.
  - `Collections`: Related files grouped across folders without moving anything on disk (grouped by embeddings or TF-IDF fallback). Tapping a Collection opens its header (active deadlines + duplicate count) and all member files across folders.
  - `Types`: `PDFs`, `Images`, `Word Docs`, `Text`, `Large Files`, headed by the same **Internal storage** summary card with `% used` footer.
  - `Trash`: Soft-deleted files and folders kept for 30 days with countdown badges and 1-tap Restore.
- **V4 addition:** Adds a single biometric-locked `Vault` chip to the lens bar.
- **Safe deletion:** `:features:files` and `:features:cleanup` route both files and folders immediately through `FileStorageRepository.trashDocument()` and show an Undo snackbar stating that items are kept in Trash for 30 days (no blocking delete confirmation modal or redundant "Always undoable" labels).
- **Deferred indexing status (`IndexStatusCard`):** While `IMMEDIATE` sync runs, cards show *"Indexing local documents"* (or *"Indexing photos & documents"* on `FULL` passes). When camera photos or OCR model downloads are deferred, `Completed` reads *"Documents up to date"*, notes the queued charging+idle scan count, and offers a **"Scan photos now"** action.

**Inline Contextual Nudges (even with notifications off):**
- Quiet top banner when reclaimable space crosses a threshold (`Free up 340 MB · Review`).
- Subtle row pills on files that have an active insight (`Due in 12d`, `Duplicate`).

**Adaptive Contextual Action Bars:**
- **Single-item action sheet:**
  - **V1:** File quick actions `Share Clean` · `Share`; list actions `Rename` · `Move` · `Copy` · `Add to collection` (files only) · `Details` · `Trash` (files and folders)
  - **V3:** Built-in viewer adds an **`X-Ray`** toggle in the top bar (overlays highlighted dates,
    amounts, and obligations + a "Related in Collection" bottom sheet).
- **Multi-select (2+ files):**
  - **V1:** `Move` · `Copy` · `Share Clean` · `Trash`
  - **V2 (when 2 documents selected):** `Compare` lights up automatically.
  - **V3 (when 2+ files selected):** `Build Packet` lights up automatically.

### 3.3 Floating Universal Command Bar (`:features:search`, 3-Speed Progressive UX)
Tapping the floating pill (or any suggestion chip on `Now`) opens `SearchBottomSheet`, which
shows personalized zero-query suggestions plus an on-device privacy summary and responds at **three
speeds**:
1. **Layer 1: Instant (0 ms, while typing):** matching filenames, paths, and Collection names (including `METADATA_ONLY` and `FAILED` files).
2. **Layer 2: Hybrid Semantic & Keyword (~50 ms):** dual-path candidate-chunk BM25 + ObjectBox HNSW fused via RRF (degrading seamlessly to candidate-chunk BM25 when AICore is unavailable), with highlighted snippets and `Page N` / `OCR` badges.
3. **Layer 3: Ask RAG & Interactive UI (~2 to 5 s):** grounded on-device Gemini Nano answer cards (when AICore is ready) with highlights and clickable page-level source chips.

---

## 4. Key V1 User Flows

### 4.1 Share Clean Flow (On-Device Redaction + Watermark)
1. User taps **`Share Clean`** from a file row, viewer, or multi-select bar.
2. **Preview & Auto-Detect:** Highlights SSN, national IDs, Luhn credit cards, international `+` and labeled local phones, email, bank codes (routing, SWIFT/BIC, IFSC, sort code, BSB, transit), and addresses.
3. **Toggle & Fine-Tune:** Tap boxes to toggle redaction, drag custom boxes over signatures/faces, or add an optional diagonal watermark.
4. **Flatten & Share:** Permanently rasterizes redacted pixels (no hidden text layer, no EXIF) into a PNG/JPEG or A4-default `PdfDocument` (preserving source page sizes when supplied).

### 4.2 Notification -> `Now` Deep Link Flow
1. `POST_NOTIFICATIONS` is requested once at runtime on API 33+ after storage access is granted.
2. Background `IndexWorker` only shows a foreground progress notification when `totalCount > 0` (no-op scans stay silent).
3. Tapping a deadline notification deep-links into `Now` carrying only `insightId`; tapping a duplicate or weekly storage digest notification deep-links into `Review & clean` (`Cleanup`). Acting on an insight or swiping away an individual notification updates `InsightStatus` in sync across both surfaces.

### 4.3 Onboarding & On-Device Privacy Flow
- **Feature slides (swipeable 3-page pager with `Skip` and no visible Back button, `On your phone` badge):**
  1. **Instant search:** searching inside PDFs, documents, and screenshots offline (`espresso-manual.pdf` + `IMG_receipt_scan.jpg`, `Photo` badge).
  2. **Share Clean:** hiding private details (IDs, bank details, phone numbers) with an optional watermark and `"Hidden info removed"` pill.
  3. **Collections:** grouping related files across `WhatsApp`, `Downloads`, and `Screenshots` without moving anything on the phone.
- **Step 1 (`STEP 1 OF 2`):**
  - Progress bar (when notification step will follow on first run), hero illustration, **"Allow access to your files"**, rationale cards (**"All your folders"** and **"100% on your phone"**), **"Allow file access"**, and **"About permissions"** explainer sheet (*Only your personal files*, *Everything stays on your phone*, *Your folders stay untouched*).
  - Returning users who already completed onboarding and later revoke storage access jump straight here without replaying the slides.
- **Step 2 (`STEP 2 OF 2 · OPTIONAL`, API 33+ when not yet granted):**
  - Progress bar (2/2, no back arrow), live scan status pill (sync begins immediately on storage grant), stacked notification previews (deadline reminder and quiet indexing progress), **"Helpful reminders, no spam"**, calm `Now`-tab note, **"Allow notifications"**, and **"Not now"**.
  - `onboardingCompleted` is persisted in `UserPreferences` once the user accepts, declines, or skips notifications (or automatically on API < 33 / already-granted notifications).
- **Settings (`:features:settings`):**
  - Hero card: **"On-device privacy"** (*"Your files, OCR text, and local index stay on this device. Cloud backup is disabled and documents are never uploaded."*) with no internet permission copy or permissions button.
  - Grouped sections for **On-device intelligence** (Local AI model status and setup for shared Gemini Nano via Android AICore, OCR toggle, Smart collection names toggle), **Index & folders** (Index inspector with live counts and full-scan trigger, Excluded folders picker, Wipe AI index), and **Proactive insights** (Deadline reminders, Duplicate alerts, Weekly storage digest toggles, plus an Android 13+ notification-off banner), followed by a quiet centered version footer on debug builds.

---

## 5. Safe-by-Default Cleanup UX

1. **Plain-language rationale:** explains why items match (identical hash, perceptual image match, content-verified or same-folder version chain).
2. **Smart default:** keeps the newest / highest-resolution / best-named copy.
3. **Zero hard deletes:** primary action is always `Move to Trash` with a 30-day Trash retention window.

---

## 6. Shared Component Catalog

`Now`, `Ask`, and notification deep links render the same Material 3 Compose components:
`DocumentCard` · `FactCallout` · `Timeline` · `DuplicateGroup` · `StorageSavingsCard` ·
`ComparisonTable` · `MiniChart` · `ActionRow`.
