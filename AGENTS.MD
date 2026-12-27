# Agents Notes

## General Guidelines

@AGENT_CODING_GUIDELINES.md

Prefer Google's `android` CLI for these; the `android-cli` skill covers installing it, and its help lists the commands.

- **Android docs:** search them with it before searching the web.
- **Compose UI changes:** render the `@Preview` and look at the image before calling the change done. No device needed.

## Architecture and Module Layering

Read [docs/README.md](docs/README.md) for full product, design, and technical context (`PRODUCT.md`, `DESIGN.md`, `TECH.md`, `RECIPES.md`).

### Non-Negotiable Constraints

- **100% on-device, zero network:** No `INTERNET` permission, no cloud models, no telemetry dependencies.
- **SDK floor:** `minSdk 31` (Android 12+), `compileSdk 37`, `targetSdk 37`. Fast deterministic features run broadly across Android 12+ devices; heavier on-device LLMs are gated via Play targeting and runtime capability checks.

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

## Stacked PRs (`gh stack`)

Use `gh stack` to break multi-step or multi-module changes into small, reviewable stacked PRs wherever possible (layering bottom-up from `:libs:*` -> `:data:*` -> `:features:*` -> `:app`).

- If `gh stack` is not installed in the current environment, install it first with `gh extension install github/gh-stack`.
- Typical flow: `gh stack init` (start a stack from `main`), `gh stack add <branch>` (layer the next PR on top), `gh stack submit` (push and create/update PRs), and `gh stack sync` (keep the stack rebased and synced with remote).

## Dependency Injection

This project uses [Metro](https://github.com/ZacSweers/metro) for Dependency Injection.
Please ensure you use Metro annotations and setup for any new components or dependencies.
Do not use Dagger or Hilt.

## Dependency Changes

Dependency Guard fails CI when the libraries we ship change. After changing one on purpose, run
`./gradlew dependencyGuardBaseline` and commit the updated list in `app/dependencies`.

## Dispatchers

Always inject dispatchers instead of hardcoding `Dispatchers.IO`, `Dispatchers.Main`, etc.
Use `dev.bongballe.libs.base.annotation.WithDispatcherType` annotation with
`dev.bongballe.libs.base.DispatcherType` enum to inject the appropriate `CoroutineContext` or
`CoroutineDispatcher`.

Example:

```kotlin
class MyRepository(
  @WithDispatcherType(DispatcherType.IO) private val ioContext: CoroutineContext
) {
  suspend fun doWork() = withContext(ioContext) { ... }
}
```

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

Refer to `features/browser/src/test/kotlin/dev/bongballe/features/browser/FileItemScreenshotTest.kt`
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
