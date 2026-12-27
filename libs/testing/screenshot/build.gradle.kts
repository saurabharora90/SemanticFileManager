plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.screenshot"
}

foundry {
  features {
    compose()
  }
}

dependencies {
  api(platform(libs.compose.bom))
  api(project(":libs:testing:roborazzi"))
  api(libs.bundles.compose.test)
  api(libs.compose.runtime)
  api(libs.robolectric)
  api(libs.roborazzi)

  implementation(project(":libs:theme"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.compose.foundation)
}
