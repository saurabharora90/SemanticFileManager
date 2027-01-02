# Code Review Guidelines

Principles for reviewing pull requests in this repository. Apply these as a Staff Engineer: focus on
architectural fit, system design, concurrency, data safety, and real-world failure modes rather
than surface-level style nits. For the mandatory pre-handoff blind review loop on features, bug
fixes, and refactors, as well as full-codebase audits and root-cause remediation workflows, follow
the [codebase-audit-and-hardening](../.agents/skills/codebase-audit-and-hardening/SKILL.md) skill.

---

## 1. Reviewer Mindset

- **Prioritize what actually matters.** Spend review budget on correctness, data loss, concurrency
  hazards, architectural drift, privacy guarantees, and mobile resource limits.
- **Verify real-world reachability before flagging an edge case.** Do not audit a method or state
  transition in isolation from its call graph. Before raising a race, cancellation flaw, or
  failure mode, trace the real production callers, owning `CoroutineScope`s, UI interaction timing
  (for example, millisecond local operations versus multi-step confirmation dialogs), and any
  downstream self-healing paths. Skip non-Android or desktop-only edge cases that cannot happen on
  real Android storage (such as case-differing sibling filenames on case-insensitive Android
  external storage), contrived failure modes requiring multiple independent faults to coincide, and
  defensive boilerplate that adds complexity without protecting against realistic Android runtime
  behavior.
- **Calibrate severity to likelihood and impact, not worst-case possibility.** Reserve high or
  blocking severity for defects that can realistically affect users, corrupt or lose data, violate
  privacy constraints, or leave new production code paths untested. If a real but narrow-window
  bug has a trivial, zero-complexity fix (such as reordering two lines), frame it candidly as a
  minor cleanup rather than inflating it to a blocker; if guarding against a low-probability case
  adds non-trivial state or machinery, drop it.
- **Ground suggestions in repository conventions first.** Check [AGENTS.MD](../AGENTS.MD) and these
  guidelines before proposing alternative primitives or patterns so review feedback never recommends
  approaches the codebase intentionally avoids.
- **Take a clear technical stance.** When a PR introduces an architectural tradeoff or diverges
  from the docs, evaluate it from first principles against the product goals and recommend a
  concrete direction instead of punting the decision back without a point of view.
- **Favor root-cause fixes over bandaids.** Push back on workarounds layered on top of a flawed
  design (such as patching a temporary storage mechanism or working around a broken visibility
  contract instead of fixing the underlying boundary). If a component repeatedly generates edge-case
  findings across two or more review rounds, stop patching symptoms and redesign ownership, state
  flow, or platform-primitive usage from first principles.
- **Independent blind review.** For every feature, bug fix, refactor, or codebase audit, run a
  blind review loop before reporting the task complete: spawn a fresh zero-context reviewer per
  pass, triage findings against real Android reachability, trigger a first-principles redesign when
  a component repeatedly surfaces edge-case issues, and repeat until `ALL CLEAR`.

---

## 2. Product, Privacy, and Architecture Alignment

- **Check against the source of truth.** Verify that new modules, backends, and user flows align
  with [PRODUCT.md](PRODUCT.md), [DESIGN.md](DESIGN.md), [TECH.md](TECH.md),
  [RECIPES.md](RECIPES.md), and [AGENTS.MD](../AGENTS.MD). Flag silent downgrades of product
  commitments (such as choosing an API that cannot run in required background contexts or dropping
  structured UX outputs).
- **Enforce non-negotiable constraints.**
  - Verify documents, extracted text, OCR text, embeddings, and ObjectBox data never leave the device (`allowBackup="false"`, exclude-all backup rules, and ML Kit `datatransport` telemetry stripped). `INTERNET` is permitted for analytics, crash reporting, Play Services OCR downloads, and model delivery.
  - Inspect transitive dependencies and merged manifest components whenever a new library is added
    (watch for hidden telemetry transports, background services, or broadcast receivers).
  - Verify zero-move safety and undoable cleanup semantics for any code that touches user storage.
- **Respect module boundaries.** Enforce `:app -> :features:* -> :data:* -> :libs:*`, `:api`/`:impl`
  separation, pure domain models in `:libs:model`, and no framework/WorkManager leakage into
  `:data:*` layers.

---

## 3. System Design and Anti-Over-Engineering

- **Every abstraction must pay rent.** Question:
  - Single-implementation interfaces that are not needed as a test seam at a platform, I/O, or ML
    boundary.
  - Thin holder/wrapper classes that force multiple consumers to maintain duplicate constructors or
    lifecycle boilerplate.
  - Premature schema types, unused constructor flags, or dead fallback implementations that nothing
    currently wires or consumes.
- **Verify cross-module contracts end-to-end.** When a PR changes the granularity, threading, or
  error semantics of a producer (for example, how a layer tokenizes output, signals availability,
  or reports transient quota errors), check how downstream consumers and stacked PRs interact with
  that contract.
- **Prefer platform and coroutine primitives over hand-rolled state machines.** Flag detached
  background write queues where structured `withContext(...)` suffices inside an already bounded
  pipeline, custom retry chains that re-implement WorkManager's `Result.retry()` and
  `ExistingWorkPolicy.KEEP`, redundant `synchronized` wrappers around thread-safe primitives like
  `LruCache`, and duplicated client acquisition, leasing, or error-eviction code across backends.

---

## 4. Coroutines, Concurrency, and Lifecycle

- **Main-safety is mandatory.** Every `suspend` function must be safe to call from
  `Dispatchers.Main`. The function doing blocking disk I/O, database access, Binder IPC, or heavy
  CPU work must switch internally using `withContext(...)` with an injected dispatcher.
- **Match the dispatcher to the work.** Flag blocking disk/DB reads or synchronous Binder IPC
  running on `DispatcherType.DEFAULT`; those belong on `DispatcherType.IO`.
- **Treat locks (`synchronized` and `Mutex`) as a code smell.** Scrutinize `synchronized` blocks,
  `Mutex` locks (especially any `Mutex` held across I/O, downloads, or slow IPC), dual-locking
  schemes, manual reference counting, and hand-rolled lock + `StateFlow` mirrors over persistent
  stores. Prefer structured concurrency: native reactive primitives (such as ObjectBox
  subscriptions via `callbackFlow`), single-flight `CompletableDeferred`, coroutine child-job
  lifecycle ownership, or a single-owner `Channel`/actor. Reserve single-thread dispatchers
  strictly for native/JNI thread affinity.
- **Check cancellation and scope ownership.**
  - Flag `runCatching` or broad `catch (Throwable)` around suspending calls that swallow
    `CancellationException`.
  - Question stored `CoroutineScope`s in repositories when a plain `suspend` function already gives
    the caller lifecycle ownership.
  - Watch for eager thread/executor creation in app-scoped singletons for optional features that may
    never execute on a given device.
- **Scrutinize background schedulers and native lifecycles.**
  - Verify unique WorkManager policies cannot self-cancel an active worker or silently discard
    `Result.retry()`.
  - Verify `close()`/`dispose()` methods do not trigger lazy initialization, leak native memory, or
    race with in-flight work.
  - Verify polling or progress loops stop cleanly on failure/cancellation and avoid redundant work
    when state has not changed.
- **Reject eager catches that hide crashes.** Flag broad `catch (RuntimeException)`,
  `catch (Exception)`, or corruption-swallowing fallbacks (such as catching `IOException` /
  `CorruptionException` on local stores to return defaults) added just to avoid crashing. Failing
  fast surfaces real bugs and corruption instead of silently masking them.
- **Enforce a single `StateFlow` per `ViewModel`.** Flag `ViewModel`s that expose multiple
  `StateFlow`s or `Flow`s for Compose to collect independently; upstream flows should be combined
  inside the `ViewModel` into one immutable `StateFlow<*UiState>`. Inside complex `ViewModel`s,
  also flag split internal mutable flows, `@Volatile` projection shadows, and manual
  `var *Job: Job?` tracking where one internal state flow, a pure derived `UiState`, and structured
  `collectLatest` loaders eliminate stale-state races by construction.

---

## 5. Data Integrity, Resource Safety, and Mobile Performance

- **Protect user files and local state.**
  - Metadata or recovery records must be written before moving/mutating user files (with rollback on
    failure), and partial output files must be cleaned up on error.
  - Missing or revoked runtime permissions must fail safely and never be interpreted as an empty
    filesystem that wipes persisted state.
  - Cold-start persistence paths (reading after process death before any sync runs) must hydrate
    correctly without blocking the main thread.
- **Bound memory and algorithmic complexity.**
  - User-controlled files (large text files, archives, multi-page PDFs, high-res images) must be
    streamed or capped to prevent OOMs.
  - Flag superlinear hotspots (`O(N^2)` full-file rewrites, `O(N^3)` loops, N+1 database queries,
    or per-item IPC inside loops) that will miss mobile latency budgets as real user storage grows.

---

## 6. Pragmatic Testing Discipline

- **Test real behavior, not libraries.**
  - Require functional tests backed by real stores or deterministic fakes (never mocks) that cover
    real invariants, failure paths, and cross-component behavior.
  - Do **not** ask for tests that only verify third-party library behavior (for example, default
    serialization round-trips when no custom serializer/adapter exists) or tautological wiring and
    inventory tests.
- **Watch for tests that mask bugs.** Check that tests actually exercise the production data shape
  and code paths (rather than overriding default thresholds, feeding simplified inputs that bypass
  real parsing/mapping, or substituting a fake that skips the branch under test).
- **Avoid redundant or overly heavy tests.** Flag unit tests that duplicate flows already verified
  by Roborazzi `*ScreenshotTest`s, misnamed screenshot tests, and Robolectric tests used for pure
  domain or `ViewModel` logic that can run on the fast JVM runner with shared fakes.
