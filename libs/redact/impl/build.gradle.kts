plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.bongballe.libs.redact.impl"
  testOptions {
    unitTests.isIncludeAndroidResources = true
  }
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":libs:redact:api"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)

  testImplementation(libs.androidx.exifinterface)
  testImplementation(libs.bundles.common.test)
  testImplementation(libs.kotlinx.serialization.json)
  testImplementation(libs.robolectric)
}
