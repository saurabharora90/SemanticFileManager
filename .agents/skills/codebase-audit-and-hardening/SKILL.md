---
name: codebase-audit-and-hardening
description: Runs first-principles Android codebase audits, root-cause architectural fixes, bottom-up stacked PR remediation, and the blind independent code review loop before completing work. Use before reporting any feature, bug fix, or refactor complete, when evaluating a codebase or module for correctness, concurrency, state management, performance, over-engineering, or redundant tests, or when repeated review rounds expose edge-case bugs that signal a deeper system design flaw.
---

# Codebase Audit and Hardening

## Core Principle

Fix defects at their architectural root using structured concurrency, single-owner state, and native platform primitives rather than layering edge-case patches. Apply strict Android runtime realism so engineering effort goes only to bugs that can actually happen on Android devices.

## Entry Paths

Select the path matching the task:

- **Path A: Feature Work, Bug Fixes, and Refactors (Default Before Reporting Complete):** After implementing and verifying changes, before opening or finalizing a PR or reporting the task complete, run **Phase 4** (Blind Independent Code Review Loop) on `<base>..HEAD` plus any uncommitted edits. If a component hits two or more rounds of edge-case patches or clustered findings, run **Phase 2** (Root-Cause Redesign Circuit Breaker) before patching again. Repeat Phase 4 with a brand-new zero-context reviewer until `ALL CLEAR`, then run **Phase 5** when submitting a PR. Pure documentation or comment-only edits with no code or behavior changes may skip the code review loop unless requested.
- **Path B: Codebase or Module Audit:** Run **Phase 1 -> Phase 2 -> Phase 3 -> Phase 4** (until `ALL CLEAR`) **-> Phase 5**.

## Phase 1: Parallel Read-Only Audit

Partition the codebase by architectural layer (`:libs:*`, `:data:*`, `:features:*`, `:app`) and audit each slice in parallel without modifying files. Evaluate five buckets per slice:

1. **Correctness, concurrency, and data safety**: cancellation swallowing, main-thread blocking, dispatcher mismatches, native/handle leaks, non-atomic writes, permission-revocation wipe risks, and cold-start hydration.
2. **System design and anti-over-engineering**: split state ownership, hand-rolled platform re-implementations, duplicated lifecycle boilerplate across backends, unnecessary locks, single-implementation wrappers without a test seam, and unused parameters or dead code.
3. **Mobile and Compose performance**: superlinear loops, N+1 DB or IPC queries, full-table float-array deserialization, unbounded file/image loads, per-recomposition allocations in lazy lists, and animations read too high in composition.
4. **Test quality and redundancy**: unit tests duplicating Roborazzi `*ScreenshotTest` flows, misnamed screenshot tests, Robolectric tests used for pure JVM logic, mocking libraries instead of real stores or fakes, and tests masking bugs with simplified inputs or overridden defaults.
5. **Dead code and hygiene**: unused Gradle features/dependencies, orphaned resource entries, stray generated files, and stale documentation.

Before promoting any finding to the fix list, apply the **Android Reality Filter**:

- Trace real production callers, owning `CoroutineScope`s, UI interaction timing, and downstream self-healing paths instead of analyzing functions in isolation.
- Drop non-Android or desktop-only edge cases that cannot happen on real Android storage (for example, case-differing sibling filenames in the same directory on case-insensitive Android external storage).
- Separate engineering hardening from unbuilt future product features and intentional design choices (such as a light-only theme). Do not conflate missing V1 product scope with runtime defects.

## Phase 2: Root-Cause Redesign Circuit Breaker

When a single component takes two or more rounds of edge-case patches, or collects multiple findings in the same review pass, stop patching symptoms and redesign it from first principles using three checks:

1. **Lifecycle ownership**: Does every async operation run inside an explicit owner (`suspend` caller scope, `viewModelScope`, or one shared holder) with no detached background scope or ad-hoc job field?
2. **Single source of truth**: Is durable and derived state owned by one immutable model (with derived outputs computed purely from it), rather than split flows, `@Volatile` shadows, or manual mirror caches?
3. **Platform primitives**: Are we re-implementing behavior that coroutines, Android, WorkManager, Coil, or ObjectBox already guarantee natively?

Read [references/android-system-design-patterns.md](references/android-system-design-patterns.md) for the concrete patterns to apply during redesigns.

## Phase 3: Bottom-Up Stacked Remediation (`gh stack`)

Group verified fixes into small, cohesive stacked PRs layered strictly bottom-up:

1. `:libs:*` core hardening, domain models, extraction, redaction, theme defaults, and API Gradle cleanup.
2. `:libs:design` UI performance, thumbnail caching, Compose animation deferral, and screenshot test cleanup.
3. `:data:*` concurrency, shared lifecycle holders, database schema/query optimization, and indexing algorithms.
4. Shared test-fakes module and core `:features:*` hardening.
5. Complex `:features:*` state-pipeline unification, Compose performance, and JVM ViewModel test cleanup.
6. `:app` composition root, deep links, background schedulers, platform guards, and docs.

Execution rules:

- Use `gh stack` (`gh stack init`, `gh stack add <branch>`, `gh stack rebase --no-trunk`, `gh stack sync`) so PRs are linked as a GitHub Stack, never relying on `--base` alone.
- Never amend commits. Add new commits for each verified fix or review round.
- Keep verification module-scoped while iterating (`:<module>:spotlessCheck`, `:<module>:ciDetekt`, `:<module>:ciUnitTest`, `:<module>:verifyRoborazziRelease`, etc.).
- At stack tip, confirm `.github/workflows/ci.yml` tasks and run the full repository verification gate before requesting the final independent review.

## Phase 4: Blind Independent Code Review Loop

Run an independent review before opening or finalizing a PR and before reporting any feature, bug fix, refactor, or audit remediation complete (and again after any architectural redesign):

1. Spawn a **brand-new read-only subagent** (zero reuse of prior reviewer conversations).
2. **Do not leak prior context**: omit what you fixed, how many review rounds happened, design rationales, and known edge cases.
3. Direct the reviewer only to:
   - Repository rules and docs (`docs/REVIEW_GUIDELINES.md`, `AGENTS.MD`, `AGENT_CODING_GUIDELINES.md`, and `docs/*.md`).
   - The change scope (`<base>..HEAD` plus `git diff` for any uncommitted edits) via `git log`, `git diff --stat`, and full reads of changed files.
   - Explicit Android-focused scope: report only genuine, actionable Android runtime bugs, structured concurrency/cancellation defects, state-management or data-flow bugs, resource/native-handle leaks, data-corruption/security bugs, or clear guideline violations. Ignore non-Android edge cases, intentional constraints, and unbuilt future features.
   - Output contract: report severity, file path and line numbers, concrete Android failure scenario, and minimal root-cause fix direction for each real finding; end with `ALL CLEAR` when no genuine actionable Android issues remain.
4. Triage findings against real Android reachability. If findings cluster on one component, trigger Phase 2 instead of patching individual branches. Re-run Phase 4 with a fresh reviewer after fixes until it returns `ALL CLEAR`.

## Phase 5: PR Submission, CI, and Mergeability Gate

1. Verify a clean working tree (never stage build outputs, `.kotlin/`, or generated `.bak` files).
2. Submit the PR:
   - **Single PR:** push the branch and open a non-draft PR targeting `main` with `gh pr create --base main --head <branch> --title "..." --body "..."`.
   - **Stacked PRs:** inspect `gh stack view` and submit non-draft linked PRs with `gh stack submit --auto --open`. Polish each PR title and concise summary via `gh pr edit`, preserving any `gh stack` navigation footer verbatim.
3. Watch CI to green on the PR targeting `main` (`gh pr checks <pr> --watch -i 20`), noting that `.github/workflows/ci.yml` runs on PRs targeting `main`.
4. Confirm via `gh pr list --state open --json number,state,baseRefName,headRefName,mergeable,url` (or `gh pr view <pr>`) that every PR is `OPEN`, chained bottom-up if stacked, and none report `CONFLICTING`.
