# Agents Notes

## General Guidelines

@AGENT_CODING_GUIDELINES.md

### Android CLI

Prefer Google's `android` CLI for these; the `android-cli` skill covers installing it, and its help lists the commands.

- **Android docs:** search them with it before searching the web.
- **Compose UI changes:** render the `@Preview` and look at the image before calling the change done. No device needed.
- **Running apps without an emulator (`apksim`):** Google's lightweight APK simulator runs compiled APKs directly on desktop ART (macOS Apple Silicon or Linux `x86_64`) without booting an emulator. It is hidden behind the `ANDROID_CLI_APKSIM=1` environment flag (`android --help` hides `apksim` unless set); enable it with `export ANDROID_CLI_APKSIM=1` (or prefix commands) and check `ANDROID_CLI_APKSIM=1 android apksim -- --help` for usage. Use an emulator or physical device for what `apksim` does not simulate (Google Play Services, runtime permission dialogs, cross-app intents, camera/hardware sensors, and final release checks).
- **Navigating and inspecting a running app (`layout` and `input`):** Do not take screenshots just to eyeball pixel coordinates for taps or swipes. Use the structured UI hierarchy and selector-based input instead:
  - Inspect the active screen as JSON with `android layout` (returns text, `resource-id`, `content-desc`, interactions, state, and bounds; pass `--pretty` or `--full` as needed).
  - Drive UI interactions by selector with `android input` (for example, `android input tap 'text=Submit'`, `android input text '<value>' 'id=search_input' --submit`, `android input scroll 'scrollable=true' --dir=down --until='text=Settings'`, `android input swipe '<selector>' --dir=left`, `android input key back`). Pass `--device=<serial>` before the subcommand when multiple targets are connected.
  - If `android layout` or `android input` is not supported against an `apksim` instance (for example, `apksim` runs one app per process and does not support `uiautomator dump` or `adb shell input`), fall back to `apksim`'s control commands (`ANDROID_CLI_APKSIM=1 android apksim -- ctl <instance> dump-views` for the JSON view/Compose semantics hierarchy and exact element bounds, and `ctl <instance> input tap|swipe|text|key ...`) rather than guessing coordinates from screenshots.
  - Reserve `android screen capture` (or `ctl <instance> screenshot`) for visual verification, rendered images, or `WebView` content that is missing from the layout tree.

## Architecture and Module Layering

Read [docs/README.md](docs/README.md) for full product, design, and technical context (`PRODUCT.md`, `DESIGN.md`, `TECH.md`, `RECIPES.md`), and [docs/REVIEW_GUIDELINES.md](docs/REVIEW_GUIDELINES.md) when reviewing pull requests. Use [codebase-audit-and-hardening](.agents/skills/codebase-audit-and-hardening/SKILL.md) for codebase audits, root-cause redesigns, and the mandatory pre-handoff blind independent review loop on features, bug fixes, and refactors.

### Non-Negotiable Constraints

- **Documents never leave the device:** User files, extracted text, OCR text, embeddings, and the local ObjectBox index stay strictly on-device (`android:allowBackup="false"`, exclude-all backup rules, and ML Kit `datatransport` telemetry components stripped in `AndroidManifest.xml`). Network (`INTERNET`) is allowed for analytics, crash reporting, Play Services OCR downloads, and model delivery, never for uploading user documents or logging content/PII.
- **Global, full-storage, no hardcoded US assumptions:** Scan all primary external storage (excluding `Android/data`, `Android/obb`, dot-prefixed hidden entries, and `.semantic_file_manager_trash`). Keep tokenization, OCR (locale-aware multi-script Play Services ML Kit v2 with Play Services model install and Share Clean Latin fallback on all images), PII detection, PDF page sizing (ISO A4 default), deadlines, and c-TF-IDF dossiers international and data-driven.
- **SDK floor:** `minSdk 31` (Android 12+), `compileSdk 37`, `targetSdk 37`. Fast deterministic features run broadly across Android 12+ devices; optional LLM features use shared system-managed Gemini Nano via Android AICore with runtime availability checks (zero per-app LLM model weights). Light-only theme is intentional; `android:supportsRtl="true"` is enabled.

### Layering and Dependency Direction

```text
:app  -->  :features:*  -->  :data:*  -->  :libs:*
```

Module names will evolve as the project grows. Follow these layer responsibilities and dependency boundaries rather than hardcoding a fixed module list:

1. **`:libs:*` — Stateless primitives, domain models, and shared UI infrastructure**
   - Holds pure domain models (zero Android, database, or ML dependencies — never persistence `@Entity` types or wire payloads), coroutine/DI primitives, stateless utilities (extraction, formatting, redaction, chunking), design tokens/theme, shared UI component catalogs, and test harnesses.
   - **Boundary:** `:libs:*` modules may depend on other `:libs:*` modules where appropriate, and **never** depend on `:data:*`, `:features:*`, or `:app`.

2. **`:data:*` — Stateful repositories, storage, filesystem access, and on-device AI backends**
   - Owns all state, persistence (databases/vector stores), filesystem I/O, embedding/LLM runtimes, and indexing/analysis pipelines.
   - **Boundary:** `:data:*` modules depend only on `:libs:*` and sibling `:data:*` contracts — **never** on `:features:*` or `:app`. Public APIs should expose pure domain types from `:libs:*` and keep database entities, Android storage internals, and ML SDK types internal.
   - **Background work:** Keep indexing and analysis as pure suspending/`Flow` APIs (no `WorkManager` inside `:data:*`) so they stay fast and testable on the JVM.

3. **`:features:*` — UI screens, ViewModels, and feature-scoped state**
   - Owns user-facing screens, UI state holders/ViewModels, and feature-level interaction logic.
   - **Boundary:** Depend on `:libs:*` and `:data:*` interfaces/repositories. **Never** depend directly on another `:features:*` module (compose navigation/cross-feature flows in `:app`), and never touch persistence or ML SDKs directly.

4. **`:app` — Composition root and Android system entry points**
   - Wires the dependency graph (Metro `AppGraph`), top-level navigation, Android system integrations (`WorkManager` workers, `MediaStore` triggers, notifications, deep links, `FileProvider`), and permission/capability flows.

### Naming and Testing Rules for New Modules

- **Namespaces:** `dev.bongballe.libs.<name>`, `dev.bongballe.data.<name>`, `dev.bongballe.features.<name>` (with `.api` / `.impl` suffixes on split modules).
- **`:api` / `:impl` split & internal by default:** Split service modules into `:api` (public interfaces/contracts) and `:impl` (implementations). Consumers (`:features:*`, sibling `:data:*`) depend only on `:api`; only `:app` depends on `:impl`. Inside `:impl`, `@ContributesBinding(AppScope::class)` classes are `public` (Metro cannot bind `internal` classes across non-friend Gradle modules), while all supporting helpers and internal state stay `internal`. Never leave `@ContributesBinding` on `internal` classes in library modules. When cross-module tests need a test helper, mark it `@VisibleForTesting`.
- **Co-located evals:** Keep module-specific evals and their checked-in fixtures inside the owning module's `src/test/` so tests can access `internal` code directly. Only introduce a `:libs:testing:*` module when multiple modules genuinely share test helpers.
- **Fakes only, no mocks:** Never use mocking libraries. Use real implementations (e.g., real in-memory/temp-dir DB in JVM tests) and deterministic fakes at ML or platform boundaries.
- **Functional tests only:** Every test must verify real functional behavior or invariants that matter to the app. Do not write tautological, wiring-only, or inventory tests (such as asserting that a hardcoded list of models all expose a serializer) that break or require maintenance every time a class is added without catching real bugs.
- **Keep tests lean and properly scoped:** Share cross-module deterministic fakes in a dedicated test-fakes module, name pure Roborazzi tests `*ScreenshotTest`, avoid redundant unit tests that duplicate flows already verified by screenshot tests, and prefer the pure JVM test runner over Robolectric when a domain class or ViewModel has no Android framework dependency.

## Pull Requests

Opening or pushing to a PR is not complete until CI is green and the PR has no merge conflicts. Never hand back to the user right after running `gh pr create` or `git push` while checks are still queued, running, failing, or unverified.

### Pre-Handoff Independent Review Loop

Before reporting any feature, bug fix, or refactor complete (and before handing back a PR), run the blind independent review loop from [codebase-audit-and-hardening](.agents/skills/codebase-audit-and-hardening/SKILL.md): spawn a brand-new read-only zero-context reviewer per round inspecting only repo docs/guidelines and the change diff (`<base>..HEAD` plus uncommitted edits), triage findings against real Android reachability, fix verified defects (redesigning from first principles if a component hits two or more rounds of edge-case patches), and repeat with a fresh reviewer until `ALL CLEAR`.

### CI Monitoring and Mergeability

- **Wait for the latest commit's CI checks to finish:** After opening or updating a PR targeting `main`, wait for GitHub to register the `PR Checks` (`build`) workflow run for the latest pushed `headRefOid` (check `gh run list --branch <headRefName> --commit <headRefOid> --json databaseId,status,conclusion`), then monitor it to completion with `gh pr checks <pr> --watch -i 20`. Do not treat an empty check list right after a push, or stale green checks from an earlier commit, as passing CI. Full CI runs can take several minutes, so run watch/polling in the background instead of timing out early.
- **Fix CI failures end-to-end:** If any check fails, inspect the failure logs with `gh run view <run-id> --log-failed` (and download `lint-reports`, `roborazzi-reports`, or `roborazzi-failures` artifacts via `gh run download <run-id>` when needed), fix the root cause (Spotless formatting, Android Lint, Detekt, Dependency Guard baselines, unit tests, or Roborazzi screenshot baselines), push the fix, and repeat monitoring until all checks pass.
- **Confirm zero merge conflicts before handoff:** After CI passes, query `gh pr view <pr> --json number,baseRefName,headRefOid,mergeable,mergeStateStatus`. If `mergeable` is `UNKNOWN`, wait a few seconds and re-check until GitHub finishes computing it. Never hand back a PR in `CONFLICTING` or `DIRTY` state: rebase onto the latest base branch (`git fetch origin && git rebase origin/<base>`, never merge `main` into the feature branch since `main` requires linear history), re-run affected local checks, push with `--force-with-lease`, and wait for the new CI run to go green.
- **Stacked PRs targeting non-`main` branches:** `.github/workflows/ci.yml` triggers on `pull_request` targeting `main`, so monitor CI to green on the bottom PR targeting `main` (and on any upper PR once it is rebased onto `main`), while confirming every open PR in the stack is `MERGEABLE` and running scoped local verification on upper branches.
- **Only exception (external infrastructure outages):** Only hand back without green CI if a failure is clearly an external infrastructure issue (such as a GitHub Actions runner outage or upstream download failure) after retrying once with `gh run rerun <run-id> --failed`, and explicitly report the failing run URL and error.

### Stacked PRs (`gh stack`)

Use `gh stack` to break multi-step or multi-module changes into small, reviewable stacked PRs wherever possible (layering bottom-up from `:libs:*` -> `:data:*` -> `:features:*` -> `:app`).

- **Install first if missing:** Run `gh extension install github/gh-stack`.
- **Always link PRs as a GitHub Stack (never rely on `--base` alone):** Plain `git push` plus `gh pr create --base <parent-branch>` only sets the base branch and **does not** link PRs into a Stack on GitHub. Always create and push stacked PRs with `gh stack submit` (from a stack started via `gh stack init` and grown with `gh stack add <branch>`). If PRs already exist, link them bottom-to-top with `gh stack link <pr-or-branch> <pr-or-branch> ...` so GitHub creates and renders the linked Stack object.
- **Rebase and sync when lower layers change or merge:** Whenever a lower PR is updated or merged (especially squash-merges into `main`), rebase and push the remaining stack instead of leaving stale bases or conflicts. Use `gh stack sync` (or `gh stack rebase` plus `gh stack push`; if managing branches manually, rebase with `git rebase --onto` and push atomically with `git push --atomic --force-with-lease`). Never merge the base branch into child PRs when a rebase is needed, and re-verify affected tests and Roborazzi goldens after rebasing.
- **Verify before handing back:** Confirm with `gh pr list --state open --json number,baseRefName,mergeable` that zero stacked PRs are `CONFLICTING`, that `gh stack link` / `gh stack submit` reported the linked GitHub Stack URL, and that CI is green on the PR targeting `main`.

## Dependency Injection

This project uses [Metro](https://github.com/ZacSweers/metro) for Dependency Injection.
Please ensure you use Metro annotations and setup for any new components or dependencies.
Do not use Dagger or Hilt.

## Dependency Changes

Dependency Guard fails CI when the libraries we ship change. After changing one on purpose, run
`./gradlew dependencyGuardBaseline` and commit the updated list in `app/dependencies`.

## Local Verification vs. CI

Keep local Gradle runs scoped to affected modules and tests, and rely on `.github/workflows/ci.yml` for the full repository matrix on PRs (then monitor the PR until CI is green and conflict-free, per the Pull Requests section above).

- **Build and test only what changed:** Run module-scoped tasks for touched modules (for example, `:<module>:compileDebugKotlin`, `:<module>:testDebugUnitTest --tests <AffectedTestClass>`, `:<module>:spotlessCheck`, and `:<module>:detekt`).
- **Avoid slow repo-wide tasks locally unless directly relevant:**
  - Skip `:app:lintDebug` and root `lintDebug` on routine edits (they transitively build and analyze release and unit-test lint models across every module); only run module-scoped lint when touching manifests, resources, or lint rules.
  - Skip unscoped `spotlessCheck`, `ciDetekt`, `testReleaseUnitTest`, and `globalCiVerifyRoborazzi` for localized edits; run `:<module>:verifyRoborazziDebug` only when changing UI or screenshot tests, and `dependencyGuard` only when changing dependencies.
  - For root build changes (`settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`), run only the minimal representative build or test needed to verify the change locally and let CI validate the rest of the repo.

## Logging

Use Square `logcat` (`com.squareup.logcat:logcat`) for all app logging.

- Log via `logcat { ... }` / `logcat(LogPriority.WARN) { ... }` and format exceptions with `Throwable.asLog()`.
- Never use `android.util.Log` or `println`.
- **Privacy rule:** never log raw document contents, OCR text, chunk text, matched PII strings
  (`RedactionRegion.matchedText`), or full LLM prompts/responses. Log operational metadata only
  (counts, durations, file types/names/paths, error codes, and fallback decisions).

## Coroutines, Dispatchers, and Concurrency

Always inject dispatchers instead of hardcoding `Dispatchers.IO`, `Dispatchers.Main`, etc.
Use `dev.bongballe.libs.base.annotation.WithDispatcherType` annotation with
`dev.bongballe.libs.base.DispatcherType` enum to inject the appropriate `CoroutineContext` or
`CoroutineDispatcher`.

- **Main-safety:** Every `suspend` function must be safe to call from `Dispatchers.Main`. The
  function that performs blocking I/O, Binder IPC, or heavy CPU work owns switching via
  `withContext(...)`; never push dispatcher selection onto callers (ViewModels, Composables, or
  other repositories).
- **Match the dispatcher to the work:** Use `DispatcherType.IO` for disk/database I/O, filesystem
  operations, and synchronous Binder IPC. Use `DispatcherType.DEFAULT` for pure CPU work. Never run
  blocking I/O or Binder IPC on `DispatcherType.DEFAULT`.
- **Avoid locks (`synchronized` and `Mutex`) in coroutine code:** Treat `synchronized` blocks,
  `Mutex` locks, dual-locking schemes, manual ref-counting, and hand-rolled lock +
  `MutableStateFlow` mirrors as a code smell. `synchronized` pins threads and ignores
  cancellation, and holding a `Mutex` across I/O, network downloads, or slow IPC creates
  head-of-line blocking for unrelated readers. Prefer structured concurrency: native reactive
  primitives (such as ObjectBox `BoxStore.subscribe(...)` wrapped in `callbackFlow`),
  single-flight `CompletableDeferred` / `AtomicReference` state transitions, coroutine child-job
  lifecycle ownership, or a single-owner `Channel`/actor. Reserve a dedicated single-thread
  dispatcher strictly for native/JNI APIs that require thread affinity.
- **Cancellation and lifecycle ownership:** Never swallow `CancellationException` in broad
  `catch (Throwable)` blocks or `runCatching` around suspending calls. Do not store ad-hoc
  `CoroutineScope`s in repositories when a `suspend` function already gives the caller lifecycle
  and cancellation ownership, and avoid eagerly spawning background threads or executors for
  optional features that may never run.
- **Prefer platform primitives and shared lifecycle holders:** Favor structured `withContext(...)`,
  WorkManager's native `Result.retry()` plus `ExistingWorkPolicy.KEEP` delayed queues, and already
  thread-safe primitives (`LruCache`) over detached write channels, custom retry chains, or
  duplicated per-backend client lifecycle and eviction code (extract one shared holder in
  `:libs:base` instead). When a component needs repeated edge-case patches, redesign its ownership
  and data flow from first principles.

Example:

```kotlin
class MyRepository(
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext
) {
  suspend fun doWork() = withContext(ioContext) { ... }
}
```

## Error Handling and Fail-Fast

- **Fail fast on unexpected errors and data corruption:** Do not add eager or broad `catch` blocks (`catch (RuntimeException)`, `catch (Exception)`, `catch (Throwable)`, or corruption-swallowing fallbacks on local stores such as DataStore) just to avoid crashing. Crashing on corruption or unexpected failures lets us detect what went wrong instead of silently masking broken state.
- **Catch only specific, expected, recoverable failures:** Catch only concrete exception types at the boundary that genuinely handles them (for example, `IOException` or `SecurityException` on unreadable user files, `OcrUnavailableException`, `ActivityNotFoundException` on external intents, or transient AICore/quota exceptions that map to `Result.retry()`). Always rethrow `CancellationException`.

## ViewModels and UI State

- **Single `StateFlow` per `ViewModel`:** Every `ViewModel` must expose only one `StateFlow` (a single immutable `*UiState`) for Compose to subscribe to (via `collectAsStateWithLifecycle()`), never multiple `StateFlow`s or `Flow`s that UI composables collect separately. Combine upstream repository flows inside the `ViewModel` into that single state flow.
- **Single internal state owner:** Inside complex `ViewModel`s, prefer one internal `MutableStateFlow` (holding user state, loaded data, and projections) that synchronously derives the public `UiState`, plus structured `collectLatest` loader loops, over split mutable flows, `@Volatile` projection shadows, and manual `var *Job: Job?` cancellation fields.

## Shared UI Components (`:libs:design`)

Use `:libs:design` as the single source of truth for reusable Compose UI components across `:app` and `:features:*`:

- **Look in `:libs:design` first:** Before building any new UI component in a feature or app module, inspect `:libs:design` to see whether a shared component already covers the pattern.
- **Build shared components with slot APIs:** When a component will be reused across screens or modules, implement it in `:libs:design` (depending only on `:libs:theme` and `MaterialTheme` tokens) with Compose slot APIs (`@Composable () -> Unit` parameters) instead of rigid primitive-only parameters or boolean layout flags. Follow Material 3 conventions by exposing default slot composables on a top-level `object <ComponentName>Defaults` (not a private-constructor class) and accepting state objects with sensible defaults (such as `sheetState: SheetState = rememberSfmBottomSheetState()`).
- **Refactor rigid components instead of duplicating them:** If an existing component in `:libs:design` is close to what you need but too rigid, refactor it to expose slots or configurable defaults rather than creating a second variant or copying it into a feature module.
- **Keep showcases and test fixtures out of `src/main`:** Put screenshot harnesses and fixtures in `src/test/` with one focused test class per composable rather than adding showcase or preview files to production source sets.

## Screenshot Tests

This project uses [Roborazzi](https://github.com/takahirom/roborazzi) for screenshot testing.

### Guidelines

- **Rule**: Use `dev.bongballe.libs.screenshot.BongBalleRoborazziRule`.
- **Configuration**:
  - Annotate test class with `@RunWith(AndroidJUnit4::class)` and
    `@GraphicsMode(GraphicsMode.Mode.NATIVE)`.
  - Use `createComposeRule()` from `androidx.compose.ui.test.junit4.v2`.
  - Use `setContentWithTheme` extension to set content.
  - Use `captureRoboImage()` to capture the screenshot.
- **Output**: Screenshots are saved in `src/test/screenshots`.

### Example

Refer to `features/files/src/test/kotlin/dev/bongballe/features/files/FilesFoldersScreenshotTest.kt`
for a complete example.

## Module Creation

This project uses [Slack Foundry](https://github.com/slackhq/foundry) to configure modules.

### Guidelines

1. **Plugins**: Apply `libs.plugins.foundry.base` along with `android.library`.
   AGP compiles Kotlin itself, so do not apply `kotlin.android`.
2. **Namespace**: Define the Android namespace.
3. **Foundry Configuration**: Use the `foundry` block to enable features such as:

* `compose()`: Enables Jetpack Compose support.
* `metro()`: Enables Metro dependency injection support.
* `android { features { snapshotTests() } }`: Enables screenshot testing support (e.g., for
  feature modules).

### Example `build.gradle.kts`

```kotlin
plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.bongballe.features.myfeature"
}

foundry {
  features {
    compose() // if using compose
    metro() // if using DI
    // other foundry features like Moshi
  }
  android {
    features {
      snapshotTests() // if adding screenshot tests
      robolectric() // if using Robolectric
    }
  }
}

dependencies {
  implementation(project(":libs:base"))
  // ... other dependencies
}
```
