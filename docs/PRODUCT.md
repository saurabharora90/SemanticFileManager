# Ship Docs: Product

> A full file manager for Android, made for 2027: your files are organised, searchable by meaning,
> and the app tells you what matters in them. **Everything runs on your phone. Nothing is uploaded,
> ever.**

Docs: **PRODUCT** (this: what and why) · [TECH](TECH.md) (how) · [PITFALLS](PITFALLS.md) (traps) ·
[STATUS](STATUS.md) (where we are) · [ENHANCEMENTS](ENHANCEMENTS.md) (later).

---

## Problem

People keep their lives in files on their phones: leases, insurance policies, bills, receipts,
IDs, warranties, plus everything that arrives through WhatsApp and Downloads. Today:
- **Files are dead weight.** Deadlines buried in PDFs get missed (renewals, expiries, bill due
  dates).
- **Finding anything means remembering a file name.** Search doesn't understand meaning.
- **Storage fills up with copies and old versions**, and cleaning up is tedious and risky.
- **AI help means uploading private documents** to someone's cloud, which people rightly don't
  want for leases, IDs and medical records.

## Target user

- Owners of **high-RAM Android phones** (hardware floor in [TECH](TECH.md)) who keep important
  documents on the device and value privacy enough to pay for it.
- Typical jobs to be done:
  - "Tell me before something in my documents expires or is due."
  - "Find that document / answer this from my documents, now."
  - "Free up space without losing anything important."
  - "Help me decide between these two (leases, offers, policies)."

## Value proposition

**A file manager that reads your documents for you, privately.** It surfaces what matters
before you ask, answers questions with real UI instead of walls of text, and never uploads a byte.

## 0. Product decisions (non-negotiable)

| Decision | Consequence |
|---|---|
| **No uploads, no cloud.** | No Firebase, no cloud models, no server. The app ships **without the `INTERNET` permission**, a privacy promise anyone can verify. |
| **Capable devices only.** | Hardware-gated via Play targeting (RAM, SoC) plus runtime check ("unsupported device" screen). No degraded cloud fallback. |
| **File manager first.** | Core file management justifies All files access on Play. AI is the 2027 layer on top. |
| **No external agents in v1.** | No AppFunctions or external assistant integration in v1. Cloud assistants cannot read our data. Later ideas live in [ENHANCEMENTS.md](ENHANCEMENTS.md). |

## Hero features

1. **Your phone tells you what matters.** New files are scanned in the background, and you get a
   notification for what's important: a deadline, a duplicate, a bill, space you can free. Tapping
   it opens a rich, interactive answer: a timeline, a duplicate review, a comparison. See §3.7.
2. **Ask your files anything, with real UI back.** Answers come as interactive cards, tables,
   timelines and charts, not walls of text, all generated on the phone. See §3.1 and §3.6.
3. **Private by construction.** No uploads, no cloud, no `INTERNET` permission. See §0 and [TECH.md](TECH.md).

## 1. Positioning

- **The core product is a real file manager.** Play policy names file managers and document
  management apps as the intended use of `MANAGE_EXTERNAL_STORAGE`.
- **The 2027 layer is private AI:** ask across your files, proactive heads ups, intelligent
  clean-up, comparisons. All on-device.
- **Pitch:** *"Your files never leave your phone. Check the permissions: we can't even reach the
  internet."*

## 2. Core file manager (table stakes)

- Browse, search, copy, move, rename, share (to apps the user picks), trash (undoable), restore
- Storage overview (by folder, type, app)
- Recent files, favorites
- Messaging app documents (WhatsApp, Telegram) alongside Documents and Download.
  `Android/media` is part of shared storage, so All files access covers it.
- Play review screenshots and the demo video must show this first.

## 3. AI features

### 3.1 Ask (in-app on-device RAG + Gemma 4 E2B)
- **App-orchestrated retrieval + Gemma 4 E2B (LiteRT-LM):** retrieve relevant chunks, deadlines,
  duplicates, or file metadata from the local index, then pass grounded context to Gemma 4 E2B.
- **Generative UI:** see §3.6.
- **Sources** on every answer; tapping one opens the file at the cited page.
- **Follow-ups** keep recent conversation turns in context, with automatic compaction or reset on
  context overflow.
- **Destructive actions** (like trashing a document) always require explicit in-app confirmation.

### 3.2 For you (storage savings and clean-up)
On-device and deterministic, built from data already in the index (sizes, hashes, embeddings).
- **"Free up 340 MB" card:** sums the sizes of the copies you'd remove per duplicate group
  (exact plus near), with a suggested copy to keep (newest, best quality, best name).
  -> **Review & clean**.
- **Version chains:** `lease.pdf`, `lease-final.pdf`, `lease-final-2.pdf`, `lease (1).pdf`
  -> keep the latest, archive the rest.
- **Superseded documents:** an old insurance card when a newer policy exists, an expired passport
  scan.
- **Large and stale files:** big files untouched for 12+ months.
- **Other apps' space:** "WhatsApp is using 4.2 GB · [Clean up in WhatsApp]" through
  `StorageManager.getManageSpaceActivityIntent()`. Needs `QUERY_ALL_PACKAGES`.
- Everything goes to the undoable trash, never a hard delete.

### 3.3 Heads up, auto-scan and notifications
- **Auto-scan new documents:**
  - A WorkManager job triggered by MediaStore content-URI changes (`JobInfo.TriggerContentUri`,
    notify for descendants). Content triggers can't be periodic or persisted, so the worker
    re-schedules itself after each run.
  - Detect what changed with `MediaStore.getGeneration()` (more robust than file dates). Do a
    full rescan when `MediaStore.getVersion()` changes.
  - Daily periodic job as a safety net.
  - Only new or changed files are embedded (incremental index).
- **What we detect:**
  - Deadlines: expires, renews, due, valid until, appointment, next service
  - Bills: due date plus amount
  - **Duplicates on arrival:** "You already have this file (lease-2026.pdf)"
  - Detection is deterministic in the background, plus Gemma enrichment overnight while charging
    ([TECH.md](TECH.md) §1.2).
- **Notifications:**
  ```
  New: Renters insurance policy
  Renews Nov 15, 2026 · in 3 weeks
  [Add to calendar]  [Open]  [Remind me later]
  ```
  - **Add to calendar:** `ACTION_INSERT` on `CalendarContract.Events`, all-day, prefilled. No
    calendar permission needed; the user confirms in their calendar app. Nothing leaves the app
    except to an app the user picks.
  - **Reminders** 7 days and 1 day before each deadline, from the daily job.
  - **Duplicate on arrival:** [Review] opens the in-app confirm-and-trash flow. A notification
    never deletes directly.
  - **Channels:** *New document insights*, *Deadline reminders*.
  - **Dedupe store:** each (document, date) is notified once. **Batching:** one summary when
    many files arrive together.
- **In-app Heads up list** (Topics / Insights tab) with an "Add to calendar" button per item.

### 3.4 Comparisons (Gemma pipeline)
- **Compare any two documents:** select two -> side-by-side key-terms table.
- **"What changed?" diffs** between versions (lease 2025 vs 2026), with changes highlighted.
- **"Which is better?"** pros and cons cards.
- Run as an app-orchestrated pipeline: retrieve the relevant pages of both documents -> one Gemma
  prompt -> structured JSON (key, value A, value B) -> A2UI `ComparisonTable`.

### 3.5 Organisation
- **Topics:** documents grouped by meaning (clustering over EmbeddingGemma vectors). Gemma labels
  the clusters overnight.
- **Smart rename:** `Scan_0042.pdf` -> "Rent receipt - Jan 2026.pdf" (Gemma, suggested and never
  automatic).
- **Suggestion chips** generated from the user's actual indexed files.

### 3.6 Generative UI (A2UI, fully on-device)
- **A custom component catalog** (A2UI Compose renderer, custom components on Material 3):
  - **DocumentCard:** first-page thumbnail, name, folder, actions (open, share, compare)
  - **FactCallout:** a big date or amount with its source chip
  - **ComparisonTable:** differences highlighted, with an optional "better" marker per row
  - **Timeline:** heads-up dates in order, each with Add to calendar
  - **StorageSavingsCard:** reclaimable size, progress bar, Review action
  - **DuplicateGroup:** keep/trash toggles (two-way data binding)
  - **ActionRow:** Add to calendar · Share · Compare · Open
  - **MiniChart:** bill amounts over months
- **Target: model-generated A2UI.**
  - The app advertises its catalog to Gemma 4 E2B (LiteRT-LM) with constrained/schema decoding
    against the A2UI catalog schema.
  - The model writes A2UI messages directly: surfaces, components from our catalog, data model.
  - The app validates them with `a2ui-engine` and renders native Compose.
  - Validation errors go back to the model for self-correction (at most once), and user actions
    go back as events.
  - Answers can mix any components (for example, a fact + a timeline + actions).
- **Two-way:** component actions (calendar, trash, compare, open) go back as A2UI events to the
  app.
- **Guardrails stay generic:** invalid components are rejected and reported back (never guessed),
  and one presentation per turn. No question-specific rules.
- **Fallback (only if the spike in [TECH](TECH.md) §3 fails its exit criteria):**
  - *A2UI-lite:* the model emits catalog component names and properties only; the app fills in
    ids, the flat component list, surface messages and defaults. Same catalog, same renderer, so
    moving up to full A2UI later means removing a layer, not rewriting UI.

### 3.7 Insights pipeline: one insight, two surfaces
The hero feature. It ties together auto-scan (§3.3), For you (§3.2) and the catalog (§3.6).

```
new file ─► BG scan (WorkManager, MediaStore trigger)
              └─► Insight store (ObjectBox): {kind, documents, date, bytes, status}
                     ├─► Notification (short form) ──tap──┐
                     └─► "For you" feed (full A2UI) ◄─────┘ deep link to that insight
```

| Insight | Notification | Tap opens (catalog component) |
|---|---|---|
| Deadline found | "Renters insurance renews Nov 15" · [Add to calendar] | **Timeline**, scrolled to the item |
| Duplicate on arrival | "You already have lease-2026.pdf" · [Review] | **DuplicateGroup** (keep/trash toggles) |
| Storage savings | "Free up 340 MB" (at most weekly) | **StorageSavingsCard** -> Review |
| New version of a doc | "New lease version: 3 terms changed" | **ComparisonTable**, old vs new |
| Bill arrived | "Electric \$84 due Oct 3 · up 18%" | **FactCallout** + **MiniChart** |

- **One renderer:** the feed, the deep link and the chat render the same catalog components from
  the same stored insight. A notification never claims something the app can't show.
- **Deep link:** an explicit, immutable `PendingIntent` carrying only the insight id. It opens the
  For you tab scrolled to that card.
- **Status:** `NEW -> SEEN -> DONE / DISMISSED`, synced across the notification and the feed.
  Nothing is notified twice.
- **Throttling:**
  - Deadlines and duplicates arrive in near real time; savings and summaries at most weekly.
  - Many new files at once produce one summary notification.
  - Per-type toggles in settings, plus the system channels.
- **Notification actions never delete.** Destructive actions always land in-app behind
  confirmation.
- **Detection:** deterministic in the background, plus Gemma enrichment overnight while charging
  ([TECH.md](TECH.md) §1.2).

## v1 non-goals

- Cloud models, servers, accounts, sync, or any upload (see §0).
- External assistants / AppFunctions (deferred, see [ENHANCEMENTS](ENHANCEMENTS.md)).
- Images, video and audio understanding (documents only: PDF, DOCX, TXT, MD).
- Scanned PDFs without a text layer (no OCR in v1).
- Documents that live only in cloud apps (Drive, Gmail, Adobe).
- Low-RAM devices unable to run Gemma 4 E2B.

## Success metrics

| Area | Metric | Why |
|---|---|---|
| Activation | % of installs that grant All files access and finish the first index | Nothing works without it |
| Hero: insights | Notification -> open rate; % of insights acted on (calendar added, duplicate reviewed) | Proves "tells you what matters" |
| Hero: ask | Answer acceptance (source tapped, no rephrase), time to first answer | Proves answers are useful and fast |
| Clean-up | MB freed per user per month; undo rate | Value delivered, and trust (a low undo rate means good suggestions) |
| Trust | Notification opt-out rate; uninstall within 7 days | Are we noisy or creepy |
| Retention | D7 / D30 retention | Product-market fit |

Measuring without uploads: all metrics stay **on-device by default**. Any aggregate reporting
must be an explicit opt-in or come from Play Console data only.

## Pricing (open)

Options to decide before launch:
- one-time purchase vs subscription
- a free core file manager with AI as a paid tier

Constraint: no accounts or servers, so licensing goes through Play Billing only.

## Risks and open questions

| Risk / question | Mitigation / next step |
|---|---|
| Gemma quality and latency on device | Spikes in [TECH](TECH.md) §3 decide the hardware floor |
| Play rejects All files access | Lead with core file management; demo video; document management use case is named in the Android docs |
| Notifications feel noisy | Throttling, per-type toggles, weekly digests (§3.7) |
| Users expect cloud documents | Clear "files on this phone" positioning; save-to-phone flows |
| Measuring success with no telemetry | Decide: opt-in aggregate stats vs Play Console only |
| Pricing model | Decide before Phase 1 launch |

## Phased plan

| Phase | Scope |
|---|---|
| **0. Foundation** | `minSdk 31`, strip `INTERNET` and legacy storage permissions, `:libs:model` and architecture docs |
| **1. Data layer** | `:libs:extract` (PDF with `PdfRenderer`/`PdfRendererPreV`, DOCX, TXT/MD), `:data:files`, `:data:embedding`, `:data:index` (ObjectBox HNSW, hybrid search, duplicates, deterministic deadlines & insights) |
| **1.5 Spikes** | [TECH.md](TECH.md) §3 spikes: EmbeddingGemma backend, Gemma 4 E2B latency/RAM/A2UI exit criteria, Play AI packs |
| **2. File manager core + Play** | §2, permission flows, device gating, Play declarations, no `INTERNET` |
| **3. Catalog + Insights (hero)** | §3.6 custom A2UI catalog, §3.7 WorkManager auto-scan + For you + deep-linking notifications |
| **4. Ask, Comparisons & Organisation** | §3.1 Ask, §3.4 comparisons, §3.5 topic labels, smart rename, overnight enrichment |

Deferred ideas: [ENHANCEMENTS.md](ENHANCEMENTS.md).
