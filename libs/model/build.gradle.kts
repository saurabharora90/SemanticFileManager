plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.bongballe.libs.model"
}

dependencies {
  api(libs.kotlinx.serialization.core)

  testImplementation(libs.bundles.common.test)
}
