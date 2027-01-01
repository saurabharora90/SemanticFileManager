plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}
android {
  namespace = "dev.bongballe.libs.base"
}

foundry {
  features {
    metro()
  }
  android {
    features {
      robolectric()
    }
  }
}

dependencies {
  api(project(":libs:model"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
