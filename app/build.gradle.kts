import java.io.File
import java.io.StringReader
import java.util.Properties
import org.gradle.api.Action
import org.gradle.api.Task

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.dependency.guard)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

val versionPropsText =
  providers.fileContents(rootProject.layout.projectDirectory.file("version.properties")).asText.get()
val versionProps = Properties().apply { load(StringReader(versionPropsText)) }
val appVersionCode =
  requireNotNull(versionProps.getProperty("VERSION_CODE")?.trim()?.toIntOrNull()) {
    "Missing or invalid VERSION_CODE in version.properties"
  }
val appVersionName =
  requireNotNull(versionProps.getProperty("VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }) {
    "Missing or blank VERSION_NAME in version.properties"
  }

val localPropsText =
  providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orNull
val localProps =
  Properties().apply {
    if (localPropsText != null) {
      load(StringReader(localPropsText))
    }
  }

fun signingProp(key: String, trim: Boolean = true): String? {
  fun normalize(raw: String?): String? =
    raw?.let { if (trim) it.trim() else it }?.takeIf { it.isNotEmpty() }
  return normalize(providers.environmentVariable(key).orNull) ?: normalize(localProps.getProperty(key))
}

val releaseSigningKeys = listOf(
  "RELEASE_STORE_FILE",
  "RELEASE_STORE_PASSWORD",
  "RELEASE_KEY_ALIAS",
  "RELEASE_KEY_PASSWORD",
)
val releaseSigningValues =
  releaseSigningKeys.associateWith { key ->
    signingProp(key, trim = !key.endsWith("_PASSWORD"))
  }
val missingReleaseSigningKeys = releaseSigningValues.filterValues { it == null }.keys
val hasAllReleaseSigning = missingReleaseSigningKeys.isEmpty()
val hasSomeReleaseSigning = missingReleaseSigningKeys.size in 1 until releaseSigningKeys.size
val resolvedReleaseStoreFile: File? =
  releaseSigningValues["RELEASE_STORE_FILE"]?.let { path ->
    if (File(path).isAbsolute) File(path) else rootProject.file(path)
  }

android {
  namespace = "dev.bongballe.semanticfilemanager"

  defaultConfig {
    applicationId = "dev.bongballe.semanticfilemanager"
    versionCode = appVersionCode
    versionName = appVersionName
    buildConfigField("boolean", "DEBUG_TOOLS_ENABLED", "false")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    getByName("debug") {
      storeFile = file("debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }

    if (hasAllReleaseSigning) {
      create("release") {
        storeFile = resolvedReleaseStoreFile
        storePassword = releaseSigningValues.getValue("RELEASE_STORE_PASSWORD")
        keyAlias = releaseSigningValues.getValue("RELEASE_KEY_ALIAS")
        keyPassword = releaseSigningValues.getValue("RELEASE_KEY_PASSWORD")
      }
    }
  }

  val releaseSigningConfig = signingConfigs.findByName("release")

  buildTypes {
    release {
      optimization {
        enable = true
      }
      proguardFiles("proguard-rules.pro")
      signingConfig = releaseSigningConfig
    }

    create("internal") {
      initWith(getByName("release"))
      matchingFallbacks += listOf("release")
      buildConfigField("boolean", "DEBUG_TOOLS_ENABLED", "true")
    }

    debug {
      applicationIdSuffix = ".dev"
      buildConfigField("boolean", "DEBUG_TOOLS_ENABLED", "true")
      signingConfig = signingConfigs.getByName("debug")
    }
  }

  // Note: AGP's manifest DSL only accepts a single srcFile, so src/debugTools/AndroidManifest.xml
  // replaces (rather than merges with) src/<buildType>/AndroidManifest.xml for debug and internal.
  // If build-type-specific manifest entries are ever needed, extract debugTools into a library
  // module or duplicate the provider entry.
  sourceSets {
    getByName("debug") {
      kotlin.directories.add("src/debugTools/kotlin")
      res.directories.add("src/debugTools/res")
      manifest.srcFile("src/debugTools/AndroidManifest.xml")
    }
    getByName("internal") {
      kotlin.directories.add("src/debugTools/kotlin")
      res.directories.add("src/debugTools/res")
      manifest.srcFile("src/debugTools/AndroidManifest.xml")
    }
  }

  buildFeatures {
    buildConfig = true
  }

  testOptions {
    unitTests.isIncludeAndroidResources = true
  }
}

class ValidateReleaseSigningAction(
  private val missingKeys: List<String>,
  private val checkMissingKeys: Boolean,
  private val checkStoreFile: Boolean,
  private val storeFile: File?,
) : Action<Task> {
  override fun execute(task: Task) {
    if (checkMissingKeys) {
      throw GradleException(
        "Incomplete release signing configuration. Missing keys: " +
          missingKeys.joinToString(", ") +
          ". Set all four keys via environment variables or local.properties.",
      )
    }
    if (checkStoreFile && storeFile?.isFile != true) {
      throw GradleException("Release keystore not found at ${storeFile?.absolutePath}")
    }
  }
}

val releaseSigningTasks = setOf(
  "validateSigningInternal",
  "validateSigningRelease",
  "packageInternal",
  "packageRelease",
  "signInternalBundle",
  "signReleaseBundle",
)
val validateReleaseSigningAction = ValidateReleaseSigningAction(
  missingKeys = missingReleaseSigningKeys.toList(),
  checkMissingKeys = hasSomeReleaseSigning,
  checkStoreFile = hasAllReleaseSigning,
  storeFile = resolvedReleaseStoreFile,
)
tasks.matching { it.name in releaseSigningTasks }.configureEach {
  doFirst(validateReleaseSigningAction)
}

foundry {
  features {
    compose()
    metro()
  }
  android {
    features {
      snapshotTests()
    }
  }
}

dependencyGuard {
  configuration("releaseRuntimeClasspath")
}

val hostOs = System.getProperty("os.name").lowercase()

dependencies {
  implementation(platform(libs.compose.bom))
  implementation(project(":data:embedding:api"))
  implementation(project(":data:embedding:impl"))
  implementation(project(":data:files:api"))
  implementation(project(":data:files:impl"))
  implementation(project(":data:index:api"))
  implementation(project(":data:index:impl"))
  implementation(project(":data:llm:api"))
  implementation(project(":data:llm:impl"))
  implementation(project(":data:preferences:api"))
  implementation(project(":data:preferences:impl"))
  implementation(project(":features:cleanup"))
  implementation(project(":features:files"))
  implementation(project(":features:now"))
  implementation(project(":features:search"))
  implementation(project(":features:settings"))
  implementation(project(":libs:base"))
  implementation(project(":libs:design"))
  implementation(project(":libs:extract:api"))
  implementation(project(":libs:extract:impl"))
  implementation(project(":libs:model"))
  implementation(project(":libs:redact:api"))
  implementation(project(":libs:redact:impl"))
  implementation(project(":libs:theme"))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.bundles.compose)
  implementation(libs.coil.compose)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.logcat)
  implementation(libs.metrox.android)
  implementation(libs.metrox.viewmodel)
  implementation(libs.metrox.viewmodel.compose)

  debugImplementation(libs.bundles.compose.debug)
  debugImplementation(libs.compose.ui.test.manifest)

  testImplementation(project(":libs:testing:fakes"))
  testImplementation(project(":libs:testing:screenshot"))
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
  when {
    hostOs.contains("mac") -> testImplementation(libs.objectbox.macos)
    hostOs.contains("win") -> testImplementation(libs.objectbox.windows)
    else -> testImplementation(libs.objectbox.linux)
  }
}
