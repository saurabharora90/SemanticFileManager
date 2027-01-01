import java.io.StringReader
import java.util.Properties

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

android {
  namespace = "dev.bongballe.semanticfilemanager"

  defaultConfig {
    applicationId = "dev.bongballe.semanticfilemanager"
    versionCode = appVersionCode
    versionName = appVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    getByName("debug") {
      storeFile = file("debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
    }

    debug {
      applicationIdSuffix = ".dev"
      signingConfig = signingConfigs.getByName("debug")
    }
  }

  buildFeatures {
    buildConfig = true
  }

  testOptions {
    unitTests.isIncludeAndroidResources = true
  }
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
