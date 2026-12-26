# Product

> A full Android file manager built for 2027: your local storage becomes a living, searchable,
> proactive personal archive — **100% on-device, with zero `INTERNET` permission.**

Docs: **PRODUCT** (what & why) · [DESIGN](DESIGN.md) (UX & surfaces) · [TECH](TECH.md) (architecture & gotchas) · [RECIPES](RECIPES.md) (implementation notes).

---

## 1. Problem & Opportunity

Every Android phone already holds its owner's real life: leases, insurance policies, tax forms,
pay stubs, bills, warranties, boarding passes, prescriptions, and IDs — scattered across `Download/`,
`WhatsApp/`, `Telegram/`, `Documents/`, and `Screenshots/`.

Today, files on a phone are broken in four ways:
1. **Folders reflect *how* a file arrived, not *what part of life* it belongs to.** Finding a lease
   or policy means remembering whether it came from WhatsApp, Chrome, or a screenshot.
2. **Half of mobile "documents" are screenshots and scanned PDFs**, which normal search ignores.
3. **Files are passive dead weight.** Renewal deadlines, duplicates, and silent bill/contract changes
   sit buried until it is too late.
4. **AI help and safe sharing force cloud uploads**, which people rightly refuse for IDs, leases,
   tax returns, and medical records.

## 2. Value Proposition

**A fast, private Android file manager that reads, organizes, protects, and surfaces what matters
in your files — without ever uploading a byte.**

- **Pitch:** *"Your files never leave your phone. Check our permissions: we can't even reach the internet."*

## 3. Non-Negotiable Principles

| Principle | Product Consequence |
|---|---|
| **Verifiably offline (`no INTERNET`).** | No servers, no cloud models, no accounts, no telemetry. The app ships without the `INTERNET` permission — a privacy promise anyone can inspect in Android Settings or in-app. |
| **File manager first.** | Core file management is fast, complete, and ad-free, justifying `MANAGE_EXTERNAL_STORAGE` on Play and delivering Day-1 utility. |
| **Deterministic-first, LLM-elevated.** | Instant daily utility (search, OCR, Share Clean, deadlines, duplicates, Dossiers) runs fast (<100 ms) without blocking on a heavy LLM. On-device LLM (Gemma 4 E2B) powers deep reasoning (Ask RAG, comparisons, smart labels/enrichment) on capable devices. |
| **Zero-move safety.** | Virtual organization (Living Dossiers) never moves user files without explicit action. Cleanup *always* goes to undoable Trash; notifications never delete directly. |

---

## 4. Product Milestones

Features are segmented into disciplined milestones so V1 ships fast and tight, while later releases
slot cleanly into the same architecture and 2-tab UI shell (see [DESIGN](DESIGN.md)).

### V1 — The Killer Core *(Initial Release)*
*Goal: Install for the best offline Android file manager; stay for instant search, Share Clean, Living Dossiers, proactive insights, and private Ask.*

1. **Core File Manager (Table Stakes)**
   - Browse, search, copy, move, rename, share (to user-chosen apps), undoable Trash, restore.
   - Storage overview (by folder, source app, and type); recent files and favorites.
   - Full shared-storage coverage including `Documents/`, `Download/`, `Screenshots/`, and messaging media (`WhatsApp`, `Telegram` via `Android/media`).
   - Other apps' space shortcut (`StorageManager.getManageSpaceActivityIntent()`).
2. **Hybrid Semantic Search + On-Device OCR**
   - Search by meaning and exact keywords (<80 ms) across **PDFs, DOCX, TXT/MD, scanned PDFs, and screenshots**.
   - Lightweight document/screenshot filtering so background OCR skips selfies and landscapes.
3. **Ask (On-Device RAG + Interactive UI Cards)**
   - Ask natural-language questions across your files from the floating Command Bar (powered by local retrieval + Gemma 4 E2B on capable devices).
   - Answers render as structured interactive Material 3 / A2UI cards (facts, timelines, comparisons, document lists) with **clickable page-level citations** — never walls of text.
   - Multi-turn follow-ups with automatic context compaction; destructive actions always require explicit in-app confirmation.
4. **Living Dossiers (Zero-Move Virtual Life Binders)**
   - Automatically groups related files scattered across `Download/`, `WhatsApp/`, `Screenshots/`, and `Documents/` into life binders (e.g., *Apartment*, *Taxes*, *Car*, *Health*, *Travel*) **without moving a single file on disk**.
   - Powered by `EmbeddingGemma` clustering with deterministic category fallbacks and overnight Gemma label refinement.
   - User-editable: rename, merge, pin to `Now`, or exclude folders.
5. **Share Clean (Offline PII Redaction + Watermarking)**
   - Before sharing any PDF or screenshot (pay stub, ID, bank statement, lease), tap **Share Clean**.
   - On-device entity detection highlights sensitive fields (SSN, credit card/account numbers, phone, email, address) with tap-to-toggle boxes plus manual drag-to-redact for signatures or faces.
   - **Permanent flattening:** burns solid black redactions directly into rasterized page pixels, strips hidden PDF text layers and EXIF metadata, and optionally stamps a custom diagonal watermark (e.g., `FOR RENTAL APPLICATION ONLY`).
6. **Proactive Insights (Notifications + `Now` Feed + Inline Nudges)**
   - Background `WorkManager` auto-scan via `MediaStore.getGeneration()` (plus daily safety-net check) writes to a single local `Insight` store (`NEW → SEEN → DONE / DISMISSED`).
   - **Deadlines:** detects renewals, expiries, due dates, appointments → notifies near real-time + 7d/1d reminders with 1-tap **`Add to calendar`** (`CalendarContract.Events` `ACTION_INSERT`, zero calendar permission needed).
   - **Duplicates & Version Chains:** exact SHA-256 + near-duplicate perceptual/embedding matches + filename chains (`lease.pdf`, `lease-final.pdf`) → notifies on arrival and weekly storage-savings digests (`Free up 340 MB`), opening an in-app keep/trash review card.
   - **Unified surfaces:** tapping any notification deep-links to the exact interactive card in `Now`; acting or dismissing syncs across both.
7. **Verifiably Offline ("Glass-Box Privacy")**
   - Runtime **"Offline Verified"** shield in Settings inspecting `PackageManager` (`INTERNET` not requested), per-folder AI exclusion toggles, and an Index Inspector with 1-tap wipe.

### V2 — Living Context & Intelligence
*Goal: Deepen daily retention — the app understands recurring patterns, bursts, and changes automatically.*

- **Temporal Bundles ("Moments"):** Collapses bursts of related files (e.g., 3 boarding passes + 2 hotel screenshots saved within minutes) into clean expandable bundles in `Now`.
- **Quick-Copy Life Cards:** Biometric-gated structured cards for policy numbers, passport details, confirmation codes, and routing numbers — 1-tap copy straight from search or `Now` without opening a 12-page PDF.
- **Silent Version Diffs & Document Comparisons:** Automatically diffs a newly arrived version (`Lease_2027.pdf` vs `Lease_2026.pdf`) to surface changed clauses, plus manual 2-doc side-by-side comparison tables.
- **Bill Drift Radar:** Tracks recurring bills/invoices over time with sparklines and flags unusual jumps (`Electric \$142 · up 28%`).
- **Smart Rename:** Suggested human-readable filenames (`Scan_0042.pdf` → `Rent receipt - Jan 2026.pdf`), always user-confirmed.

### V3 — Action & Automation
*Goal: Move from understanding files to acting on them in one tap.*

- **One-Tap Packet Builder:** Assemble 4–6 related files (e.g., rental, visa, or insurance claim packet), batch-run **Share Clean** (redact + watermark), and merge into a single ordered PDF for the Android Share Sheet.
- **Ephemeral File Auto-Expiry (TTL):** Recognizes short-lived files (boarding passes, QR tickets, menus, OTP PDFs) and offers to auto-move them to Trash after the event passes.
- **Document "X-Ray" Viewer:** Built-in native viewer with an optional X-Ray toggle highlighting dates, amounts, and obligations directly on the page + a "Related files in this Dossier" drawer.
- **Local Smart Rules:** User-defined local automation rules (e.g., auto-rename scans in `Download/`, archive superseded bank statements).

### V4 / Later — High-Stakes & Multimodal Expansion
*Deliberately deferred until core V1–V3 are rock solid.*

- **Sensitive File Radar + Encrypted Local Vault:** Proactively flags unprotected sensitive files (passports, W-2s, SSNs) in `Download/` or `WhatsApp/` and moves them into a Keystore/AES-GCM biometric vault — *requires a rock-solid backup/recovery UX so uninstalling the app never causes silent data loss.*
- **On-Device Audio / Voice Note Indexing:** Local transcription (Whisper/Moonshine) linking voice memos to Living Dossiers.
- **Opt-In External Assistant (AppFunctions):** Strictly off by default with explicit disclosure if ever added, since cloud assistants conflict with the strict zero-upload promise.
- **Cloud Sources (Drive, Gmail, Adobe):** Only via user-initiated save-to-phone / system file picker without ever adding `INTERNET` permission to the app.

---

## 5. V1 Hero Feature Details

### 5.1 One Insight Engine, Three Surfaces

```text
New / changed file ─► WorkManager (MediaStore.getGeneration())
                        └─► Insight Store (ObjectBox): {kind, docs, date, bytes, status}
                              ├─► Notification (short, throttled) ──tap──┐
                              ├─► "Now" tab card (interactive UI)  ◄─────┘ deep link
                              └─► Inline badges in "Files" & "Dossiers"
```

| Insight Kind | Notification | Tap / `Now` Card |
|---|---|---|
| **Deadline found** | *"Renters insurance renews Nov 15 · in 3 weeks"* · `[Add to calendar]` `[Open]` | **Timeline** card scrolled to item, with `Add to calendar` |
| **Duplicate on arrival** | *"You already have lease-2026.pdf (4.2 MB)"* · `[Review]` | **DuplicateGroup** card (keep/trash toggles, undoable) |
| **Storage savings** | *"Free up 340 MB across 12 files"* (at most weekly) | **StorageSavingsCard** → Review & clean |

- **Throttling & Trust:** Deadlines and arrival duplicates fire near real-time; bulk arrivals batch into one summary notification; storage digests fire at most weekly; per-type toggles live in Settings.

### 5.2 Generative & Structured UI Catalog
A single native Material 3 Compose component catalog (A2UI-backed) powers **Ask**, the **`Now` feed**, and **notification deep links**:
- `DocumentCard` (thumbnail, name, source, Open / Share Clean / Share)
- `FactCallout` (date or amount + clickable page-citation chip)
- `Timeline` (chronological deadlines with `Add to calendar`)
- `DuplicateGroup` (keep/trash toggles with "why safe" explanation)
- `StorageSavingsCard` (reclaimable MB, breakdown, Review CTA)
- `ComparisonTable` (side-by-side differences — used in Ask & V2 diffs)
- `MiniChart` (trend sparkline — used in Ask & V2 Bill Drift)
- `ActionRow` (`Add to calendar` · `Share Clean` · `Open` · `Compare`)

*(Full model-generated A2UI vs A2UI-lite fallback is decided by the spike in [TECH](TECH.md) §4.)*

---

## 6. Success Metrics

All metrics stay **on-device by default** (no telemetry SDKs). Aggregate product tracking uses Play Console metrics and optional explicit opt-in diagnostics only.

| Area | Metric | Signal |
|---|---|---|
| **Activation** | % granting `MANAGE_EXTERNAL_STORAGE` and completing initial index | Core funnel health |
| **Proactive Insights** | Notification → open rate; % of insights acted on (calendar added, duplicate cleaned) | Proves proactive value |
| **Search & Ask** | Source-tap rate without rephrase; median search (<80 ms) & Ask (<5 s) latency | Speed and answer trust |
| **Share Clean** | Weekly Share Clean exports per active user | Viral & trust wedge |
| **Cleanup** | MB freed per user per month; Trash undo rate | Value vs. false positives |
| **Trust & Retention** | Notification opt-out rate; D7 / D30 retention | Non-noisy product-market fit |

---

## 7. Open Decisions & Risks

| Decision / Risk | Status / Mitigation |
|---|---|
| **Pricing model** | Open (to finalize before launch). Zero cloud inference cost makes a **one-time Pro unlock** or **low annual pass** on top of a free core file manager viable via Play Billing (no accounts/servers). |
| **Play `MANAGE_EXTERNAL_STORAGE` review** | Lead with full core file manager in store listing, screenshots, and demo video; document management is an explicitly supported Play use case. |
| **Gemma 4 E2B RAM & latency** | Validated by spikes in [TECH](TECH.md) §4. Deterministic V1 features (File Manager, OCR, Search, Share Clean, Deadlines, Duplicates, Dossiers) run even on devices below the Gemma RAM floor. |
| **Notification fatigue** | Strict deduping, bulk-arrival batching, weekly cap on savings digests, per-type toggles. |
