plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.objectbox)
}

android {
  namespace = "dev.bongballe.data.index.impl"
}

foundry {
  features {
    metro()
  }
}

val hostOs = System.getProperty("os.name").lowercase()

dependencies {
  api(project(":data:index:api"))
  implementation(project(":data:embedding:api"))
  implementation(project(":data:files:api"))
  implementation(project(":libs:base"))
  implementation(project(":libs:extract:api"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.logcat)

  testImplementation(project(":data:embedding:impl"))
  testImplementation(project(":data:files:impl"))
  testImplementation(project(":libs:extract:impl"))
  testImplementation(libs.bundles.common.test)
  when {
    hostOs.contains("mac") -> testImplementation(libs.objectbox.macos)
    hostOs.contains("win") -> testImplementation(libs.objectbox.windows)
    else -> testImplementation(libs.objectbox.linux)
  }
}
