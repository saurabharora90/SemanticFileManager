plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.testing.roborazzi"
}

dependencies {
  api(libs.junit)
  api(libs.roborazzi)
  api(libs.roborazzi.rule)
}
