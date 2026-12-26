plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.files"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":libs:model"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.bundles.common.test)
}
