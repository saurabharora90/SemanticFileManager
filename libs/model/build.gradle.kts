plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.model"
}

dependencies {
  testImplementation(libs.bundles.common.test)
}
