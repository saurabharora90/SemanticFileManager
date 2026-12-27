# Design & UX Architecture

> Calm, tactile, Material 3 Expressive design for a 2027 Android file manager — engineered so V1
> feels complete and effortless, and V2–V4 features slot in with **zero tab bloat**.

Docs: [PRODUCT](PRODUCT.md) (what & why) · **DESIGN** (UX & surfaces) · [Mockups](mockups/README.md) (V1 Material 3 Expressive screens) · [TECH](TECH.md) (architecture & gotchas) · [RECIPES](RECIPES.md) (implementation notes).

---

## 1. Design Principles

1. **Calm over noisy.** A file manager shouldn't feel like a dashboard of anxiety or a wall of AI
   chat bubbles. Surface only what is timely, actionable, and verifiable.
2. **Progressive speed.** Never block the user on a 3-second LLM call when a 50 ms answer exists.
   Every search or tap gives instant visual feedback first and enriches gracefully.
3. **Glass-Box Privacy.** Make "offline & private" tangible in the UI — users should be able to
   *see* what is indexed, *verify* zero network access, and *control* every folder.
4. **Safe by default.** Destructive actions are always in-app, explained in plain language, and
   100% undoable via Trash.

---

## 2. The Permanent 2-Tab + 1-Bar Shell

Rather than adding new bottom-nav tabs as features grow (Folders, Topics, Ask, Insights, Vault),
the entire app lives inside **two primary destinations** plus **one persistent floating Command Bar**:

```text
┌─────────────────────────────────────────────┐
│  [ Context Header ]              [Settings] │
│                                             │
│   Active Surface: "Now"  OR  "Files"        │
│                                             │
│                                             │
│ ┌─────────────────────────────────────────┐ │
│ │  🔍  Search or ask your files...   [✨] │ │  ◄── Persistent Floating Command Pill
│ └─────────────────────────────────────────┘ │
│         [  Now  ]         [  Files  ]       │  ◄── Clean 2-Destination Bottom Nav
└─────────────────────────────────────────────┘
```

This shell stays constant from V1 through V4. Every future capability extends one of these three
surfaces cleanly.

---

## 3. Surface Breakdown (and How Features Scale V1 → V4)

### 3.1 `Now` — The Living Feed
*Purpose: Answer "What needs my attention right now?" in under 5 seconds.*

- **V1 layout (top to bottom):**
  1. **Heads-Up Cards** (driven by the unified Insight Store):
     - **Upcoming Deadlines (`Timeline`):** Chronological dates with a 1-tap `Add to calendar` chip
       and clickable source file pill.
     - **Storage & Duplicates (`StorageSavingsCard` / `DuplicateGroup`):** Reclaimable MB, keep-best
       default, and 1-tap `Move others to Trash` (with immediate Undo snackbar).
  2. **Pinned Living Dossiers Strip:** Horizontal scroll of top/pinned Dossiers (*Apartment*,
     *Taxes*, *Car*, *Health*) showing file count + any active alert dot.
  3. **Recent Activity:** Clean list of newly indexed documents & screenshots with source badges
     (`WhatsApp`, `Download`, `Screenshots`).
- **How later milestones slot in cleanly:**
  - **V2:** A compact **Quick-Copy Pin Row** (biometric-locked life cards) appears above Heads-Up;
    Recent Activity automatically collapses burst arrivals into expandable **Temporal Bundles**;
    **Silent Version Diffs** & **Bill Drift** cards appear in the same Heads-Up stream.
  - **V3:** **Ephemeral Cleanup** cards (*"3 expired boarding passes · Move to Trash?"*) appear as
    dismissible cards in the same stream.

### 3.2 `Files` — The Power File Manager (Lens-Based)
*Purpose: Fast, full-control browsing and file operations across all shared storage.*

Instead of extra bottom tabs, `Files` uses a **horizontal Lens Chip Bar** directly beneath the top
header:
- **V1 Lenses:**
  - `Folders` — Raw storage hierarchy (`Internal Storage`, `Download`, `Documents`, `Pictures/Screenshots`, `Android/media/...`).
  - `Dossiers` — **Living Dossiers** (zero-move virtual life binders). Tapping a Dossier opens its
    header (active deadlines + duplicate count) and all member files across folders.
  - `Sources` — Grouped by origin app (`WhatsApp`, `Telegram`, `Downloads`, `Screenshots`, `Documents`).
  - `Types` — `PDFs`, `Screenshots`, `Word Docs`, `Text`, `Large Files`.
  - `Trash` — Undoable soft-deleted files with retention countdown and 1-tap Restore.
- **V4 addition:** Adds a single biometric-locked `Vault` chip to the lens bar.

**Inline Contextual Nudges (even with notifications off):**
- Quiet top banner when reclaimable space crosses a threshold (`Free up 340 MB · Review`).
- Subtle row pills on files that have an active insight (`Due in 12d`, `Duplicate`).

**Adaptive Contextual Action Bars:**
- **Single-file preview / sheet:**
  - **V1:** `Open` · `Share Clean` · `Share` · `Rename` · `Move` · `Trash`
  - **V3:** Built-in viewer adds an **`X-Ray`** toggle in the top bar (overlays highlighted dates,
    amounts, and obligations + a "Related in Dossier" bottom sheet).
- **Multi-select (2+ files):**
  - **V1:** `Move` · `Copy` · `Share Clean` · `Trash`
  - **V2 (when 2 documents selected):** `Compare` lights up automatically.
  - **V3 (when 2+ files selected):** `Build Packet` lights up automatically.

### 3.3 Floating Universal Command Bar (3-Speed Progressive UX)
*Purpose: One entry point for both instant file lookup and deep on-device Ask.*

Tapping the floating pill expands a focused bottom-sheet / overlay that responds at **three speeds**:
1. **Layer 1 — Instant (0 ms, while typing):**
   - Matching filenames, folders, and Dossier names *(+ biometric-gated Quick-Copy Life Cards in V2)*.
2. **Layer 2 — Semantic & OCR (~50 ms, on pause/submit):**
   - Ranked hybrid search hits across PDFs, DOCX, TXT/MD, scanned PDFs, and screenshots, showing
     the matched text snippet, source folder badge, and page number.
3. **Layer 3 — Ask RAG & Interactive UI (~2–5 s, when phrased as a question or tapping `Ask`):**
   - Renders native Compose cards from the shared component catalog (`FactCallout`, `Timeline`,
     `ComparisonTable`, `DocumentCard`, `ActionRow`) with **clickable page-level source chips**.
   - Suggestion chips above the keyboard are dynamically generated from the user's actual indexed
     files (never generic filler prompts).

---

## 4. Key V1 User Flows

### 4.1 Share Clean Flow (Offline Redaction + Watermark)
Designed to take **under 10 seconds** end-to-end:
1. User taps **`Share Clean`** from a file row, viewer, or multi-select bar.
2. **Preview & Auto-Detect (~200–400 ms):** Page renders with translucent highlighted boxes over
   auto-detected PII (SSN, account numbers, phone, email, address).
3. **Toggle & Fine-Tune:**
   - Tap any highlighted box to toggle redaction on/off (solid black preview).
   - Drag anywhere on the page to draw a custom black box (e.g., over a signature or face).
   - Optional bottom chip: **`+ Watermark`** (presets like *"For rental application"*, *"Copy only"*,
     or custom text + date).
4. **Flatten & Share (<400 ms):** Tap **`Share Clean PDF / Image`** → permanently flattens pixels
   (zero hidden text layer, zero EXIF) into a temp cache file and opens the standard Android Share
   Sheet. Original file on disk is untouched.

### 4.2 Notification → `Now` Deep Link Flow
1. Background scan detects a deadline or duplicate and posts a compact, actionable notification.
2. Quick non-destructive actions work directly from the shade (`Add to calendar`, `Remind later`).
3. Tapping the notification body or `Review` fires an immutable `PendingIntent` carrying only the
   `insightId`, opening `Now` scrolled straight to that interactive card.
4. Acting on or dismissing the card updates `InsightStatus` (`DONE` / `DISMISSED`), clearing the
   notification and keeping both surfaces strictly in sync.

### 4.3 Glass-Box Privacy & Onboarding Flow
- **Permission rationale:** Clearly explains *why* All Files Access is needed (to manage Downloads,
  WhatsApp, and Screenshots locally) right next to the **"No `INTERNET` permission"** proof.
- **Settings → Privacy & Index:**
  - **Offline Verified Shield:** Live runtime check via `PackageManager` displaying
    `android.permission.INTERNET: Not requested · 0 bytes sent`.
  - **Index Inspector:** Total indexed docs/screenshots, index storage size, per-folder exclusion
    toggles, pause/resume indexing, and a 1-tap `Wipe AI Index` button.

---

## 5. Safe-by-Default Cleanup UX

Users avoid storage cleaners when they fear accidental deletion. Every cleanup card enforces:
1. **Plain-language rationale:** *"Identical content to `lease-2026.pdf`, lower resolution, unopened for 8 months."*
2. **Smart default:** Automatically keeps the newest / highest-resolution / best-named copy.
3. **Zero hard deletes:** Primary action is always `Move to Trash` with an immediate `Undo` snackbar
   and a 30-day Trash retention window.

---

## 6. Shared Component Catalog

`Now`, `Ask`, and notification deep links render the **exact same Material 3 Compose components**:
- `DocumentCard` · `FactCallout` · `Timeline` · `DuplicateGroup` · `StorageSavingsCard` ·
  `ComparisonTable` · `MiniChart` · `ActionRow`

Keeping one catalog ensures visual consistency, eliminates duplicated UI code, and guarantees a
notification never promises an interaction the app cannot render.
