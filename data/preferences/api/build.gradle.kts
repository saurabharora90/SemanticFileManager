plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.preferences.api"
}

dependencies {
  api(project(":libs:model"))
  implementation(libs.kotlinx.coroutines.core)
}
