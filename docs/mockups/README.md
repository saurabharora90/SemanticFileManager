# V1 UI Mockups (Material 3 Expressive)

Visual kickoff reference for implementing the V1 native Android UI in Jetpack Compose using
**Material 3 Expressive** (warm Material You dynamic color palette, generous `24dp`–`28dp` corner
radii, bold variable-weight display typography, tonal grouped containers, pill CTAs, and floating
pill toolbars).

> **Important implementation notes (overrides on early concept renders):**
> - **No privacy/model badges on daily screens:** Do **not** render the `Offline Verified` badge on
>   the `Now` header (`02-now-feed.jpg`) or the `On-device · Gemma` pill on the `Ask` header
>   (`11-ask-generative-ui.jpg`). Both live exclusively inside **Settings** (`16-settings-privacy.jpg`).
> - **Keep 2 bottom tabs (`Now`, `Files`) + Floating Command Bar:** Do **not** add a 3rd bottom tab
>   for Settings; keep Settings as the top-right gear icon.
> - **Dynamic Color:** Mockups use a warm sage/cream/terracotta Material You light palette; in code,
>   bind to Material 3 dynamic color tokens (`MaterialTheme.colorScheme`) with this warm palette as
>   the default/fallback theme in `:libs:theme`.

---

## Screen Inventory

| # | Screen / Flow | File | Key UI Patterns |
|---|---|---|---|
| 01 | **Onboarding & All Files Access** | [`01-onboarding-permissions.jpg`](01-onboarding-permissions.jpg) | Permission rationale + zero-internet proof cards, single forest-green pill CTA |
| 02 | **`Now` Living Feed** | [`02-now-feed.jpg`](02-now-feed.jpg) | Heads-Up deadline & storage cards, Pinned Dossiers strip, Recent activity, floating Command Bar *(omit header `Offline Verified` pill)* |
| 03 | **`Files` → `Folders` Lens** | [`03-files-folders-list.jpg`](03-files-folders-list.jpg) | Lens chip bar, breadcrumb + free-space pill, grouped tonal rows with inline semantic badges (`Due in 12d`, `Duplicate`) |
| 04 | **`Files` → `Dossiers` Lens** | [`04-files-dossiers.jpg`](04-files-dossiers.jpg) | Expressive bento/tonal card grid for zero-move Living Dossiers with source origin chips |
| 05 | **Living Dossier Detail** | [`05-dossier-detail.jpg`](05-dossier-detail.jpg) | Hero Dossier card with inline deadline + `+ Add to calendar`, filter chips, source badges, contextual `Ask about <Dossier>...` bar |
| 06 | **Single-Tap File Action Sheet** | [`06-file-single-tap-sheet.jpg`](06-file-single-tap-sheet.jpg) | `28dp` modal sheet, mini preview + Dossier tag, 4-column squircle actions (`Open`, highlighted `Share Clean`, `Share`, `Rename`), grouped secondary rows, detached coral `Move to Trash` |
| 07 | **Long-Tap Multi-Select** | [`07-files-multiselect-toolbar.jpg`](07-files-multiselect-toolbar.jpg) | Sage selected rows with circular checkmarks, top `N selected` + `Select all`, M3 Expressive floating pill toolbar (`Share Clean`, `Move`, `Copy`) + detached coral `Trash` button |
| 08 | **Move to Trash Confirmation** | [`08-trash-confirm-dialog.jpg`](08-trash-confirm-dialog.jpg) | `28dp` alert dialog, terracotta icon squircle, 30-day recovery copy, inner file-list preview, pill CTAs |
| 09 | **`Files` → `Trash` Lens** | [`09-files-trash.jpg`](09-files-trash.jpg) | 30-day retention banner + `Empty Trash`, per-file countdown pills, 1-tap sage `Restore` pills |
| 10 | **Universal Command Bar Search** | [`10-command-search.jpg`](10-command-search.jpg) | Layers 1 & 2: instant Dossier shortcut, semantic + OCR hits with highlighted snippets, 1-tap `Ask about '...' →` escalation pill |
| 11 | **Ask (Generative UI)** | [`11-ask-generative-ui.jpg`](11-ask-generative-ui.jpg) | Shared M3/A2UI catalog cards (`FactCallout`, `ComparisonTable`, `ActionRow`), clickable page citations, dynamic suggestion chips *(omit header `On-device · Gemma` pill)* |
| 12 | **Built-In Document Viewer** | [`12-document-viewer.jpg`](12-document-viewer.jpg) | Cited-page jump with warm amber passage highlight, floating M3 Expressive action toolbar (`Share Clean`, `Calendar`, `Share`, `More`) |
| 13 | **Share Clean** | [`13-share-clean.jpg`](13-share-clean.jpg) | Auto-detected PII highlights (`Tap to redact`), solid matte-black redaction preview, diagonal watermark, bottom tool sheet (`Auto PII`, `Draw box`, `Watermark`, `Share Clean PDF`) |
| 14 | **Review & Clean (Duplicates)** | [`14-duplicate-review.jpg`](14-duplicate-review.jpg) | Version chains & exact duplicates with rationale, sage `Keep` default, terracotta trash toggles, sticky `Move N files to Trash` CTA |
| 15 | **Android Notification Shade** | [`15-notifications-shade.jpg`](15-notifications-shade.jpg) | Proactive deadline (`Add to calendar` · `Open` · `Snooze`) and arrival duplicate (`Review` · `Dismiss`) notifications |
| 16 | **Settings & Privacy** | [`16-settings-privacy.jpg`](16-settings-privacy.jpg) | `100% Offline Verified` hero card + `Inspect permissions`, On-device intelligence (`Gemma 4 E2B`, OCR, overnight), Index inspector, Excluded folders, Proactive insights toggles |
