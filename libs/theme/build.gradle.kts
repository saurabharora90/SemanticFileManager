plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.theme"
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
  api(platform(libs.compose.bom))
  api(libs.compose.foundation)
  api(libs.compose.material3)
  api(libs.compose.ui)

  implementation(libs.androidx.core.ktx)
  implementation(libs.compose.ui.tooling.preview)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.bundles.compose.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.rule)
}
