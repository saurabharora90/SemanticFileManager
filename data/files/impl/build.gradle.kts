plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.files.impl"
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
  api(project(":data:files:api"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.exifinterface)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
