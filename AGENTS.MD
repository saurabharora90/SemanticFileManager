# Agents Notes

## General Guidelines

@AGENT_CODING_GUIDELINES.md

Prefer Google's `android` CLI for these; the `android-cli` skill covers installing it, and its help lists the commands.

- **Android docs:** search them with it before searching the web.
- **Compose UI changes:** render the `@Preview` and look at the image before calling the change done. No device needed.

## Architecture and Module Layering

Read [docs/README.md](docs/README.md) for full product and technical context (`PRODUCT.md`, `TECH.md`, `RECIPES.md`, `PITFALLS.md`, `STATUS.md`).

### Non-Negotiable Constraints

- **100% on-device, zero network:** No `INTERNET` permission, no cloud models, no telemetry dependencies.
- **SDK floor:** `minSdk 31` (Android 12+), `compileSdk 37`, `targetSdk 37`. Hardware capability (RAM, GPU/NPU) is enforced via Play Console targeting and runtime checks rather than OS version.
- **No external agents in v1:** No AppFunctions or `genai-agent` in v1; Ask, comparisons, A2UI generation, and overnight enrichment run in-process on Gemma 4 E2B (LiteRT-LM).

### Layering and Dependency Direction

```text
:app  -->  :features:*  -->  :data:*  -->  :libs:*
```

1. **`:libs:*` (stateless primitives, utilities, and UI infrastructure)**
   - `:libs:base`: Coroutine dispatchers and DI qualifiers (`@WithDispatcherType`, `@WithScope`).
   - `:libs:model`: Pure domain models (`DocumentId`, `DocumentMetadata`, `DocumentChunk`, `SearchHit`, `Insight`, `InsightStatus`, `DuplicateGroup`, `TopicCluster`, `IndexProgress`). Zero Android, database, or ML dependencies. Never place DB `@Entity` classes or A2UI payloads here.
   - `:libs:extract`: Stateless text extraction (PDF via `PdfRenderer` on API 35+ and `PdfRendererPreV` on API 31-34, DOCX via `ZipInputStream` + `XmlPullParser`, TXT/MD) and chunking.
   - `:libs:theme`: Material 3 theme and design tokens.
   - `:libs:a2ui-catalog`: Custom A2UI Compose components and validation.
   - `:libs:testing:screenshot`: Roborazzi test rules and helpers.
   - **Rule:** `:libs:*` modules never depend on `:data:*`, `:features:*`, or `:app`.

2. **`:data:*` (stateful repositories, storage, and on-device AI backends)**
   - `:data:files`: File system operations, scan roots (`Documents/`, `Download/`, WhatsApp/Telegram), SHA-256 hashing, undoable trash/restore, and `FileProvider` helpers.
   - `:data:embedding`: `TextEmbedder` contract, `EmbeddingTask`, model signature and dimension metadata, on-device implementation, and deterministic test fake.
   - `:data:index`: Vector and metadata store (ObjectBox HNSW), `DocumentIndexer` (suspending, cancellable, exposes `StateFlow<IndexProgress>`, no WorkManager dependency), `SearchRepository` (hybrid cosine + BM25), `CleanupRepository` (exact/near duplicates, version chains, stale files), `InsightRepository` (`Flow<List<Insight>>`), and `TopicRepository`.
   - `:data:llm`: Gemma 4 E2B (LiteRT-LM) pipelines (Ask RAG, comparisons, topic labels, smart rename, overnight enrichment, A2UI generation).
   - **Rule:** `:data:*` modules depend only on `:libs:*` and sibling `:data:*` contracts, never on `:features:*` or `:app`. Public APIs expose `:libs:model` types; keep persistence entities and ML SDK types internal.

3. **`:features:*` (UI screens, ViewModels, feature-scoped state)**
   - `:features:browser`, `:features:ask`, `:features:insights`, `:features:topics`.
   - **Rule:** Depend on `:libs:*` and `:data:*` interfaces/repositories. Never depend on another `:features:*` module directly, and never touch persistence or ML SDKs directly.

4. **`:app` (composition root and Android system entry points)**
   - Metro `AppGraph`, Navigation 3 wiring, WorkManager scheduling (`IndexWorker`, `MediaStore` content-URI triggers, daily jobs) delegating to `:data:index`, and permission/device-gating flows.

### Naming and Testing Rules for New Modules

- **Namespaces:** `dev.bongballe.libs.<name>`, `dev.bongballe.data.<name>`, `dev.bongballe.features.<name>`.
- **No WorkManager in `:data:*`:** Keep indexing and analysis pure suspending/Flow APIs so they run in JVM tests and can be orchestrated by WorkManager in `:app` later.
- **No mocks:** Use real stores (e.g., real ObjectBox in JVM tests) and deterministic fakes (e.g., `FakeTextEmbedder`) at ML boundaries.

## Stacked PRs (`gh stack`)

Use `gh stack` to break multi-step or multi-module changes into small, reviewable stacked PRs wherever possible (for example, `:libs:model` -> `:libs:extract` -> `:data:files` -> `:data:index`).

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
