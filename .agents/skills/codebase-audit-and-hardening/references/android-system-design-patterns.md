# Android System Design Patterns

Timeless architectural patterns distilled from Android codebase audits and root-cause redesigns. Apply these when replacing repeated edge-case patches with simpler, bug-resistant designs.

## 1. Structured Work vs. Detached Queues

**Smell:** An app-scoped `CoroutineScope`, `Channel`, and background worker pool added to make a follow-up disk write asynchronous inside a pipeline that is already bounded and suspending (for example, thumbnail generation after bounded PDF/video rendering).

**Consequences:** Read-after-write races, dropped writes under backpressure, hidden error handling, complex shutdown ordering, and extra lifecycle code with no measurable win.

**Pattern:** Keep the follow-up I/O structured inside the caller's `suspend` function with `withContext(ioContext)`. Bound concurrency at the expensive upstream stage (such as a single-threaded native renderer dispatcher) so downstream writes naturally stay bounded, cancellable, and crash-visible.

## 2. Unified Single-Flight Client Lifecycle and Leasing

**Smell:** Two or more `:data:*` backends wrapping async native, Binder, or AICore clients each maintain their own `AtomicReference`, `CompletableDeferred`, download state flag, close race logic, and per-method `catch (RemoteException)` eviction blocks.

**Consequences:** Fixing a close race, stale-handle check, or `RemoteException` eviction in one backend leaves subtle parity bugs in the others, and manual ref-counting leaks handles on cancellation.

**Pattern:** Extract one shared generic lifecycle holder in `:libs:base` that owns:

- Single-flight compare-and-set acquisition (joining concurrent callers onto one in-flight init).
- Lease-based access that prevents `close()` from tearing down a client while work is in flight, draining active leases before closing the underlying `AutoCloseable`.
- Centralized `use(..., shouldEvict = ...)` error handling so transient IPC/remote failures evict the cached handle in one place.
- Explicit `catch (ce: CancellationException) { throw ce }` ahead of broad eviction handling so cancellation never degrades into swallowed errors.

## 3. Single-Owner ViewModel State Pipeline

**Smell:** A `ViewModel` coordinates multiple internal `MutableStateFlow`s, a `@Volatile` cached projection shadow, manual request-ID maps, and half a dozen `var *Job: Job?` cancellation fields.

**Consequences:** Transient `A -> null -> A` stuck-loading states, stale-snapshot races between fast I/O completions and queued `DEFAULT` projections, duplicated mutation cleanup, and inconsistent UI emissions.

**Pattern:**

- Own all ViewModel state in one `MutableStateFlow<*InternalState>` containing user inputs/selections, loaded repository snapshots, and the latest derived projection.
- Compute the single public `StateFlow<*UiState>` synchronously via a pure `deriveUiState(internalState)` function.
- Drive projection and async loaders with structured `distinctUntilChanged().collectLatest` loops over typed request flows instead of manual `var *Job: Job?` tracking.
- Record the applied mutation snapshot reference on each projection result. Whenever the current mutation state differs from the projection's applied snapshot, overlay pending and recently committed mutations in `deriveUiState` so fast I/O completions never briefly reappear before a queued CPU projection catches up.

## 4. Platform-Native WorkManager Scheduling and Retries

**Smell:** Re-implementing WorkManager's scheduler with extra constrained retry queues, `getWorkInfosForUniqueWork().get()` state inspection, `originWorkId` tracking, `APPEND_OR_REPLACE` self-chaining, and observer-flag forwarding across retry hops.

**Consequences:** Self-cancellation hazards, dropped observer re-arms, duplicate chains, constraint drift, and dozens of lines of fragile state coordination.

**Pattern:**

- Use WorkManager's native `Result.retry()` (with configured exponential backoff) for constrained periodic runs, repeat quota failures, and non-positive retry delays.
- Reserve custom delayed one-shot retries strictly for the first unconstrained quota hit, using `ExistingWorkPolicy.KEEP` on isolated unique queues per sync mode (`IMMEDIATE` vs. `FULL`) and stamping a retry-attempt flag (`is_quota_retry = true`) so a subsequent failure falls back to `Result.retry()`.
- Await enqueue persistence (`.result.get()`) on `DispatcherType.IO` inside the worker boundary so the next retry is durable before returning `Result.success()`.
- Re-arm content observers directly inside the worker when an observer-triggered run takes the delayed-retry branch instead of forwarding observer flags through queued retry work.

## 5. Local Storage, ObjectBox, and Native Resource Safety

- **Isolate large vector blobs:** Store HNSW float-array embeddings in a separate entity from metadata and searchable text so keyword queries and full scans avoid deserializing large vectors on every row.
- **Transactional consistency:** Wrap multi-step database updates (document, chunks, vectors, deadlines) in atomic write transactions, and wrap multi-query reads (such as keyword search plus hydration, or nearest-neighbor reads) in `callInReadTx` so results reflect one consistent snapshot.
- **Crash-safe reindexing:** Scan storage before clearing old index state, and persist an explicit completion flag on the index fingerprint so an interrupted reindex resumes cleanly instead of trusting a partial corpus.
- **Hardware bitmaps and deferred recycling:** Guard against `Bitmap.Config.HARDWARE` before pixel reads. Recycle bitmaps immediately only on synchronous ownership paths; when an async ML Kit `Task` may still read the bitmap after coroutine cancellation, defer `recycle()` to `addOnCompleteListener`.
- **Guaranteed handle teardown:** Always close `MediaMetadataRetriever`, PDF renderers, cursors, streams, and abort uncommitted disk-cache editors in `use` or `finally` blocks. Avoid redundant `synchronized` wrappers around already thread-safe primitives like AndroidX `LruCache`.
- **Locale and storage safety:** Use `Locale.ROOT` for programmatic casing, keys, and regexes; use cached locale-aware formatters for user-visible strings. Guard external document/open intents against trashed paths, treat revoked storage permissions as a hard abort rather than an empty filesystem, and do not silently swallow local store corruption.

## 6. Compose Performance and Pragmatic Test Hygiene

- **Lazy list allocations:** Avoid calling `items.chunked(2)` or building intermediate grouping lists inside `LazyColumn` composition; index paired rows directly using `items((items.size + 1) / 2, ...)` so scrolling and recomposition stay allocation-light.
- **Deferred animation reads:** Read animated offsets, alphas, and scales inside layout (`Modifier.offset { ... }`) or draw (`Modifier.graphicsLayer { ... }`) lambdas instead of triggering full recomposition per frame.
- **Shared fakes over mocks:** Centralize reusable deterministic fakes in a dedicated test-fakes module (no mocking libraries) and use real temporary-dir databases/files for storage tests.
- **Right-sized test runners:** Run pure domain, algorithm, and ViewModel tests on the fast JVM unit-test runner whenever they have no Android framework dependency; reserve Robolectric for genuine Android components (WorkManager, BroadcastReceivers, manifests, intents).
- **Avoid screenshot duplication:** Name pure Roborazzi tests `*ScreenshotTest` and delete unit tests that merely duplicate flows already covered by screenshot verification, keeping unit tests focused on behavioral invariants, error paths, and concurrency contracts.
