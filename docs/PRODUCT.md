# Product

> A full Android file manager built for 2027: your local storage becomes a living, searchable,
> proactive personal archive. **Your documents, extracted text, and local index never leave your device.**

Docs: **PRODUCT** (what & why) · [DESIGN](DESIGN.md) (UX & surfaces) · [TECH](TECH.md) (architecture & gotchas) · [RECIPES](RECIPES.md) (implementation notes).

---

## 1. Problem & Opportunity

Every Android phone already holds its owner's real life: leases, insurance policies, tax forms,
pay stubs, bills, warranties, boarding passes, prescriptions, and IDs scattered across primary
storage (`Download/`, `WhatsApp/`, `Telegram/`, `Documents/`, `Screenshots/`, and user-created folders).

Today, files on a phone are broken in four ways:
1. **Folders reflect *how* a file arrived, not *what it is about*.** Finding a lease or policy
   means remembering whether it came from WhatsApp, Chrome, a custom folder, or a screenshot.
2. **Half of mobile "documents" are screenshots and scanned PDFs**, which normal search ignores.
3. **Files are passive dead weight.** Renewal deadlines, duplicates, and silent bill/contract changes
   sit buried until it is too late.
4. **AI help and safe sharing force cloud uploads**, which people rightly refuse for IDs, leases,
   tax returns, and medical records.

## 2. Value Proposition

**A fast, private Android file manager that reads, organizes, protects, and surfaces what matters
in your files without ever uploading your documents.**

- **Pitch:** *"Your documents and extracted text never leave your phone. All indexing, OCR, search, and redaction run on-device."*

## 3. Non-Negotiable Principles

| Principle | Product Consequence |
|---|---|
| **Documents never leave the device.** | User files, extracted text, OCR text, embeddings, and the local ObjectBox index stay on-device with `android:allowBackup="false"` and exclude-all backup rules. Network (`INTERNET`) is permitted for analytics, crash reporting, Play Services OCR downloads, and model delivery, never for uploading user documents. |
| **File manager first.** | Core file management is fast, complete, and ad-free, justifying `MANAGE_EXTERNAL_STORAGE` on Play and delivering Day-1 utility. |
| **Deterministic-first, LLM-elevated.** | Instant daily utility (search, OCR, Share Clean, deadlines, duplicates, Collections) runs fast (<100 ms) without blocking on an LLM. System-managed on-device Gemini Nano (via Android AICore / ML Kit GenAI Prompt API) powers deep reasoning (Ask RAG, comparisons, smart collection names) on supported devices with zero per-app model weights. |
| **Global by default.** | No US-only or English-only assumptions: locale-aware multi-script OCR (Latin, Devanagari, Chinese, Japanese, Korean with Play Services model install and Share Clean Latin fallback), international phone/bank/national-ID redaction, A4 default PDF sizing, localized date/deadline parsing, Unicode tokenization, and data-driven collection labels. |
| **Zero-move safety.** | Virtual organization (Collections) never moves user files without explicit action. Cleanup and browser deletes *always* go to 30-day undoable Trash; notifications never delete directly. |

---

## 4. Product Milestones

Features are segmented into disciplined milestones so V1 ships fast and tight, while later releases
slot cleanly into the same architecture and 2-tab UI shell (see [DESIGN](DESIGN.md)).

### V1: The Killer Core *(Initial Release)*
*Goal: Install for the best private Android file manager; stay for instant search, Share Clean, Collections, proactive insights, and private Ask.*

1. **Core File Manager (Table Stakes)**
   - Browse, search, copy, move, rename, share (to user-chosen apps), 30-day undoable Trash (for both files and directories), and restore.
   - Browser mutations route deletes through `FileStorageRepository.trashDocument()` and trigger an immediate index sync.
   - Storage overview (by folder, source app, and type); recent files and favorites.
   - Full primary external storage coverage (skipping `Android/data`, `Android/obb`, dot-prefixed hidden directories/files, and `.semantic_file_manager_trash`). Every file type's metadata is indexed (`OTHER` files stored as `METADATA_ONLY`; unreadable files as `FAILED` so they do not retry forever).
   - Other apps' space shortcut (`StorageManager.getManageSpaceActivityIntent()`).
2. **Dual-Path Hybrid Search + Multi-Script On-Device OCR**
   - Search by meaning and exact keywords (<80 ms) across **PDFs, DOCX (including headers/footers), TXT/MD, scanned PDFs, and all images**.
   - Hybrid retrieval combines candidate-chunk Okapi BM25 keyword search with ObjectBox HNSW vector search via Reciprocal Rank Fusion (RRF). When AICore / `EmbeddingGemma` is unavailable on a device, search degrades cleanly to honest candidate-chunk BM25 keyword-only mode (no synthetic hash embedder in production).
   - Locale-aware Play Services ML Kit Text Recognition v2 (Latin, Devanagari, Chinese, Japanese, Korean) runs on **all images** (deferring missing script models as `PENDING` during indexing, with best-effort Latin fallback in Share Clean).
3. **Ask (On-Device RAG + Interactive UI Cards)**
   - Ask natural-language questions across your files from the floating Command Bar (powered by local retrieval + shared Gemini Nano via Android AICore on supported devices).
   - Answers render as structured interactive Material 3 / A2UI cards (facts, timelines, comparisons, document lists) with **clickable page-level citations**, never walls of text.
   - Multi-turn follow-ups with automatic context compaction; destructive actions always require explicit in-app confirmation.
4. **Collections (Zero-Move Virtual Binders)**
   - Automatically groups related files scattered across primary storage **without moving a single file on disk**.
   - Powered by `EmbeddingGemma` agglomerative clustering with a sparse TF-IDF fallback when embeddings are unavailable, and c-TF-IDF Unicode cluster naming (no hardcoded US life categories). Foreground Gemini Nano refinement can polish names on supported devices when the app is open.
   - User-editable: rename, merge, pin to `Now`, or exclude folders.
5. **Share Clean (On-Device PII Redaction + Watermarking)**
   - Before sharing any PDF or screenshot (pay stub, ID, bank statement, lease), tap **Share Clean**.
   - On-device entity detection highlights sensitive fields (SSN, national IDs, Luhn credit cards, international `+` and labeled local phones, email, routing/SWIFT/BIC/IFSC/sort-code/BSB/transit numbers, addresses) with tap-to-toggle boxes plus manual drag-to-redact for signatures or faces.
   - **Permanent flattening:** burns solid black redactions directly into rasterized page pixels, strips hidden PDF text layers and EXIF metadata, defaults to ISO A4 sizing when page dimensions are unavailable (preserving source page dimensions when provided), and optionally stamps a custom diagonal watermark.
6. **Proactive Insights (Notifications + `Now` Feed + Inline Nudges)**
   - Background `WorkManager` sync triggered on storage-access grant, `MediaStore` content-URI observers (`KEEP` for ensure, `APPEND_OR_REPLACE` only when re-arming after completion), manual `"Scan photos now"`, and charging+idle periodic passes writes to a single local `Insight` store (`NEW -> SEEN -> DONE / DISMISSED`).
   - Foreground notifications are deferred until indexing actually has items to process (`totalCount > 0`), and `POST_NOTIFICATIONS` is requested at runtime on API 33+.
   - **Deadlines:** locale-aware parsing (ISO, month-first, day-first, month-year, and DMY/MDY disambiguated numeric dates with clause-level cue/negation binding) detects renewals, expiries, due dates, and appointments, offering 1-tap **`Add to calendar`** (`CalendarContract.Events` `ACTION_INSERT`, zero calendar permission needed).
   - **Duplicates & Version Chains:** exact SHA-256 + near-duplicate perceptual/embedding matches + content- or same-folder-verified filename chains (`lease.pdf`, `lease-final.pdf`), plus real large/stale file counts in `StorageSavings`.
   - **Unified surfaces:** tapping a deadline notification deep-links to the exact card in `Now`, while duplicate and weekly storage digest notifications open `Review & clean` (`Cleanup`); acting on a card or swiping away an individual notification syncs `InsightStatus` across both surfaces.
7. **On-Device Privacy Controls**
   - Settings highlights that files, OCR text, and the local index stay on-device with cloud backup disabled (`android:allowBackup="false"` and exclude-all rules), alongside on-device model/OCR/overnight-enrichment controls, per-folder AI exclusions, an Index Inspector with full scan and 1-tap wipe, and proactive notification preference toggles.

### V2: Living Context & Intelligence
*Goal: Deepen daily retention as the app understands recurring patterns, bursts, and changes automatically.*

- **Temporal Bundles ("Moments"):** Collapses bursts of related files into clean expandable bundles in `Now`.
- **Quick-Copy Life Cards:** Biometric-gated structured cards for policy numbers, passport details, confirmation codes, and bank numbers for 1-tap copy without opening a multi-page PDF.
- **Silent Version Diffs & Document Comparisons:** Automatically diffs a newly arrived version to surface changed clauses, plus manual 2-doc side-by-side comparison tables.
- **Bill Drift Radar:** Tracks recurring bills/invoices over time with sparklines and flags unusual jumps.
- **Smart Rename:** Suggested human-readable filenames, always user-confirmed.

### V3: Action & Automation
*Goal: Move from understanding files to acting on them in one tap.*

- **One-Tap Packet Builder:** Assemble 4 to 6 related files (rental, visa, or insurance claim packet), batch-run **Share Clean** (redact + watermark), and merge into a single ordered PDF for the Android Share Sheet.
- **Ephemeral File Auto-Expiry (TTL):** Recognizes short-lived files (boarding passes, QR tickets, menus, OTP PDFs) and offers to auto-move them to Trash after the event passes.
- **Document "X-Ray" Viewer:** Built-in native viewer with an optional X-Ray toggle highlighting dates, amounts, and obligations directly on the page + a "Related files in this Collection" drawer.
- **Local Smart Rules:** User-defined local automation rules (e.g., auto-rename scans in `Download/`, archive superseded statements).

### V4 / Later: High-Stakes & Multimodal Expansion
*Deliberately deferred until core V1 to V3 are rock solid.*

- **Sensitive File Radar + Encrypted Local Vault:** Proactively flags unprotected sensitive files in `Download/` or messaging media and moves them into a Keystore/AES-GCM biometric vault.
- **On-Device Audio / Voice Note Indexing:** Local transcription (Whisper/Moonshine) linking voice memos to Collections.
- **Opt-In External Assistant (AppFunctions):** Strictly off by default with explicit disclosure if ever added, since cloud assistants conflict with the documents-never-leave-device guarantee.
- **Cloud Sources (Drive, Gmail, Adobe):** User-initiated save-to-phone / system file picker without uploading local archives.

---

## 5. V1 Hero Feature Details

### 5.1 One Insight Engine, Three Surfaces

```text
New / changed file -> WorkManager (MediaStore content-URI observer + access grant + charging+idle periodic)
                      -> Insight Store (ObjectBox): {kind, docs, date, bytes, status}
                         |- Notification (short, throttled) --tap--+
                         |- "Now" tab card (interactive UI)  <-----+ deep link
                         +- Inline badges in "Files" & "Collections"
```

| Insight Kind | Notification | Tap / `Now` Card |
|---|---|---|
| **Deadline found** | *"Insurance renews Nov 15 · in 3 weeks"* · `[Add to calendar]` `[Open]` | **Timeline** card scrolled to item, with `Add to calendar` |
| **Duplicate on arrival** | *"You already have lease-2026.pdf (4.2 MB)"* · `[Review]` | **DuplicateGroup** card (keep/trash toggles, undoable) |
| **Storage savings** | *"Free up 340 MB across 12 files"* (at most weekly) | **StorageSavingsCard** -> Review & clean |

- **Throttling & Trust:** Deadlines and arrival duplicates fire near real-time; bulk arrivals batch into one summary notification; storage digests fire at most weekly; per-type toggles live in Settings.

### 5.2 Generative & Structured UI Catalog
A single native Material 3 Compose component catalog (A2UI-backed) powers **Ask**, the **`Now` feed**, and **notification deep links**:
- `DocumentCard`, `FactCallout`, `Timeline`, `DuplicateGroup`, `StorageSavingsCard`, `ComparisonTable`, `MiniChart`, `ActionRow`.

*(Full model-generated A2UI vs A2UI-lite fallback is decided by the spike in [TECH](TECH.md) section 4.)*

---

## 6. Success Metrics

Analytics and crash reporting may use network connectivity, while user document contents, OCR text, filenames, matched PII, and index contents are never transmitted.

| Area | Metric | Signal |
|---|---|---|
| **Activation** | % granting `MANAGE_EXTERNAL_STORAGE` and completing initial index | Core funnel health |
| **Proactive Insights** | Notification -> open rate; % of insights acted on (calendar added, duplicate cleaned) | Proves proactive value |
| **Search & Ask** | Source-tap rate without rephrase; median search (<80 ms) & Ask (<5 s) latency | Speed and answer trust |
| **Share Clean** | Weekly Share Clean exports per active user | Viral & trust wedge |
| **Cleanup** | MB freed per user per month; Trash undo rate | Value vs. false positives |
| **Trust & Retention** | Notification opt-out rate; D7 / D30 retention | Non-noisy product-market fit |

---

## 7. Open Decisions & Risks

| Decision / Risk | Status / Mitigation |
|---|---|
| **Pricing model** | Open (to finalize before launch). Zero cloud inference cost makes a **one-time Pro unlock** or **low annual pass** on top of a free core file manager viable via Play Billing. |
| **Play `MANAGE_EXTERNAL_STORAGE` review** | Lead with full core file manager in store listing, screenshots, and demo video; document management is an explicitly supported Play use case. |
| **AICore / Gemini Nano availability** | Devices without AICore embeddings degrade honestly to candidate-chunk BM25 keyword-only search and TF-IDF collection clustering. Optional LLM features (Ask, smart collection names) use shared system-managed Gemini Nano via Android AICore with runtime availability checks and foreground-only execution. |
| **Notification fatigue** | Strict deduping, bulk-arrival batching, weekly cap on savings digests, deferred foreground notifications (only when `totalCount > 0`), and per-type toggles. |
