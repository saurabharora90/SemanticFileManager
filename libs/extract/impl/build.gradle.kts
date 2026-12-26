plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.extract.impl"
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
  api(project(":libs:extract:api"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
