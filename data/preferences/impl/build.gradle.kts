plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.preferences.impl"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":data:preferences:api"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)

  testImplementation(libs.bundles.common.test)
}
