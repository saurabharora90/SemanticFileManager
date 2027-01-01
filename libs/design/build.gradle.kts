plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.design"
}

foundry {
  features {
    compose()
  }
  android {
    features {
      snapshotTests()
    }
  }
}

dependencies {
  api(project(":libs:model"))
  api(project(":libs:theme"))
  api(libs.coil.compose)
  api(libs.kotlinx.coroutines.core)

  implementation(libs.androidx.core.ktx)
  implementation(libs.compose.animation)
  implementation(libs.logcat)
  implementation(libs.telephoto.zoomable.image.coil3)

  testImplementation(project(":libs:testing:screenshot"))
  testImplementation(libs.bundles.common.test)
  testImplementation(libs.bundles.compose.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.rule)
}
