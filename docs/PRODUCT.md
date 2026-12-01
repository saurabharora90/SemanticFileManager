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

- Owners of **premium Android phones** (v1 hardware floor in [TECH](TECH.md)) who keep important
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
| **Premium devices only.** | No fallback paths for weaker hardware. Unsupported devices can't install (Play targeting) or see an "unsupported device" screen (runtime check). |
| **File manager first.** | Core file management justifies All files access on Play. AI is the 2027 layer on top. |
| **No external agents in v1.** | Every AppFunction is `ACCESS_LEVEL_SELF`. Gemini (a cloud assistant) can't read our data. Later ideas live in [ENHANCEMENTS.md](ENHANCEMENTS.md). |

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

### 3.1 Ask (in-app agent, Gemini Nano)
- **ML Kit GenAI Agent API (Gemini Nano via AICore):** multi-turn chat with our self-only
  AppFunctions as tools.
- **Generative UI:** see §3.6.
- **Sources** on every answer; tapping one opens the file.
- **Follow-ups** keep the conversation in context. On context overflow, start a new session and
  retry automatically.
- **Heavy questions** (comparisons, multi-document synthesis) are handed to the Gemma pipelines
  ([TECH.md](TECH.md) §Pipelines), not to Nano's tool loop.

### 3.2 For you (storage savings and clean-up)
On-device and deterministic, built from data already in the index (sizes, hashes, embeddings).
- **"Free up 340 MB" card:** sums the sizes of the copies you'd remove per duplicate group
  (exact plus near), with a suggested copy to keep (newest, best quality, best name).
  → **Review & clean**.
- **Version chains:** `lease.pdf`, `lease-final.pdf`, `lease-final-2.pdf`, `lease (1).pdf`
  → keep the latest, archive the rest.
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
  - Detection is deterministic, plus Gemma enrichment overnight while charging ([TECH.md](TECH.md) §Pipelines). Nano
    can't run in the background: it fails with `BACKGROUND_USE_BLOCKED`.
- **Notifications:**
  ```
  📄 New: Renters insurance policy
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
- **In-app Heads up list** (Topics tab) with an "Add to calendar" button per item.

### 3.4 Comparisons (Gemma pipeline)
- **Compare any two documents:** select two → side-by-side key-terms table.
- **"What changed?" diffs** between versions (lease 2025 vs 2026), with changes highlighted.
- **"Which is better?"** pros and cons cards.
- Run as an app-orchestrated pipeline, not an agent: retrieve the relevant pages of both documents
  → one Gemma prompt → structured JSON (key, value A, value B) → A2UI table built in code.

### 3.5 Organisation
- **Topics:** documents grouped by meaning (better clustering with EmbeddingGemma). Gemma
  labels the clusters overnight.
- **Smart rename:** `Scan_0042.pdf` → "Rent receipt – Jan 2026.pdf" (Gemma, suggested and never
  automatic).
- **Suggestion chips** generated from the user's actual files (already prototyped).

### 3.6 Generative UI (A2UI, fully on-device)
Today's prototype lets Nano choose among 3 shapes (fact, list, table), each built in code as a
plain Basic Catalog card. v1 targets fully agent-generated UI.

- **A custom component catalog** (A2UI Compose renderer, custom components on Material 3):
  - **DocumentCard:** first-page thumbnail, name, folder, actions (open, share, compare)
  - **FactCallout:** a big date or amount with its source chip
  - **ComparisonTable:** differences highlighted, with an optional "better" marker per row
  - **Timeline:** heads-up dates in order, each with Add to calendar
  - **StorageSavingsCard:** reclaimable size, progress bar, Review action
  - **DuplicateGroup:** keep/trash toggles (two-way data binding)
  - **ActionRow:** Add to calendar · Share · Compare · Open
  - **MiniChart:** bill amounts over months
- **Target: the agent generates the UI (full A2UI).** This is what A2UI is designed for.
  - The app advertises its catalog to the model (capability negotiation).
  - The model writes A2UI messages directly: surfaces, components from our catalog, data model.
  - The app validates them with `a2ui-engine` and renders native Compose.
  - Validation errors go back to the model for self-correction, and user actions go back as
    events.
  - Answers can mix any components (a fact + a timeline + actions), which the demo couldn't.
- **Who generates:** Gemma (LiteRT-LM) with constrained/schema decoding against the A2UI catalog
  schema. Nano keeps tool use and hands presentation to that step if it can't produce valid A2UI
  itself.
- **Two-way:** component actions (calendar, trash, compare, open) go back as A2UI events to the
  app, or to the agent as the next turn.
- **Guardrails stay generic:** invalid components are rejected and reported back (never guessed),
  and one presentation per turn. No question-specific rules.
- **Fallback, only if the target fails its exit criteria** ([TECH](TECH.md) §3):
  1. *A2UI-lite:* the model emits catalog component names and properties only; the app fills in
     ids, the flat component list, surface messages and defaults. Same catalog, same renderer, so
     moving up to full A2UI later means removing a layer, not rewriting UI.
  2. *Code-built (today's prototype):* the model picks a display tool (fact/list/table) and the app
     builds the A2UI.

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
| Storage savings | "Free up 340 MB" (at most weekly) | **StorageSavingsCard** → Review |
| New version of a doc | "New lease version: 3 terms changed" | **ComparisonTable**, old vs new |
| Bill arrived | "Electric $84 due Oct 3 · up 18%" | **FactCallout** + **MiniChart** |

- **One renderer:** the feed, the deep link and the chat render the same catalog components from
  the same stored insight. A notification never claims something the app can't show.
- **Deep link:** an explicit, immutable `PendingIntent` carrying only the insight id. It opens the
  For you tab scrolled to that card.
- **Status:** new → seen → done/dismissed, synced across the notification and the feed. Nothing
  is notified twice.
- **Throttling:**
  - Deadlines and duplicates arrive in near real time; savings and summaries at most weekly.
  - Many new files at once produce one summary notification.
  - Per-type toggles in settings, plus the system channels.
- **Notification actions never delete.** Destructive actions always land in-app behind
  confirmation.
- **Detection:** deterministic in the background, plus Gemma enrichment overnight while charging
  ([TECH.md](TECH.md) §Pipelines). Nano can't run in the background.

## v1 non-goals

- Cloud models, servers, accounts, sync, or any upload (see §0).
- Gemini / external agent access (deferred, see [ENHANCEMENTS](ENHANCEMENTS.md)).
- Images, video and audio understanding (documents only: PDF, DOCX, TXT, MD).
- Scanned PDFs without a text layer (no OCR in v1).
- Documents that live only in cloud apps (Drive, Gmail, Adobe).
- Mid-range devices.

## Success metrics

| Area | Metric | Why |
|---|---|---|
| Activation | % of installs that grant All files access and finish the first index | Nothing works without it |
| Hero: insights | Notification → open rate; % of insights acted on (calendar added, duplicate reviewed) | Proves "tells you what matters" |
| Hero: ask | Answer acceptance (source tapped, no rephrase), time to first answer | Proves answers are useful and fast |
| Clean-up | MB freed per user per month; undo rate | Value delivered, and trust (a low undo rate means good suggestions) |
| Trust | Notification opt-out rate; uninstall within 7 days | Are we noisy or creepy |
| Retention | D7 / D30 retention | Product-market fit |

Measuring without uploads: all metrics stay **on-device by default**. Any aggregate reporting
must be an explicit opt-in or come from Play Console data only. *(Open question below.)*

## Pricing (open)

Premium-device users are the ones who pay. Options to decide:
- one-time purchase vs subscription
- a free core file manager with AI as a paid tier

Constraint: no accounts or servers, so licensing goes through Play Billing only.

## Risks and open questions

| Risk / question | Mitigation / next step |
|---|---|
| Gemma quality and latency on device | Spikes in [TECH](TECH.md) decide the hardware floor |
| Play rejects All files access | Lead with core file management; demo video; document management use case is named in the Android docs |
| Notifications feel noisy | Throttling, per-type toggles, weekly digests (§3.7) |
| Users expect cloud documents | Clear "files on this phone" positioning; save-to-phone flows |
| Measuring success with no telemetry | Decide: opt-in aggregate stats vs Play Console only |
| Pricing model | Decide before Phase 1 launch |

## 9. Phased plan

| Phase | Scope |
|---|---|
| **0. Foundation** | Production repo toolchain upgrade (AGP 9.1+, compileSdk 37, minSdk 36; verify Foundry/Metro on AGP 9), manifest permissions, module skeleton for the port ([TECH](TECH.md) §4) |
| **0.5 Spikes** | [TECH.md](TECH.md) spikes: decides the device floor and the model stack |
| **1. File manager core + Play** | §2, permission flows, device gating, Play declarations, no `INTERNET` |
| **2. Catalog + Insights (hero)** | §3.6 custom A2UI catalog and layout spec first (every surface renders through it), then §3.7: §3.3 auto-scan + §3.2 For you + notifications that deep-link into catalog components |
| **3. Models** | [TECH.md](TECH.md) model stack: EmbeddingGemma re-index, Gemma pipelines, §3.4 comparisons |
| **4. Organisation** | §3.5 topic labels, smart rename, overnight enrichment |

Deferred ideas: [ENHANCEMENTS.md](ENHANCEMENTS.md).
