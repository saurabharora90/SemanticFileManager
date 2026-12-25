# Agents Notes

## General Guidelines

@AGENT_CODING_GUIDELINES.md

Prefer Google's `android` CLI for these; the `android-cli` skill covers installing it, and its help lists the commands.

- **Android docs:** search them with it before searching the web.
- **Compose UI changes:** render the `@Preview` and look at the image before calling the change done. No device needed.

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
