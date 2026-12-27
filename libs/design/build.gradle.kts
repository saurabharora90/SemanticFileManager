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
  api(project(":libs:theme"))

  implementation(libs.androidx.core.ktx)
  implementation(libs.compose.ui.tooling.preview)

  testImplementation(project(":libs:testing:screenshot"))
  testImplementation(libs.bundles.common.test)
  testImplementation(libs.bundles.compose.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.rule)
}
