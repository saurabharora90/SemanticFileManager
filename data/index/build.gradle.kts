plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.bongballe.data.index"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":libs:model"))
  implementation(project(":data:embedding"))
  implementation(project(":data:files"))
  implementation(project(":libs:base"))
  implementation(project(":libs:extract"))
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.kotlinx.serialization.json)
}
