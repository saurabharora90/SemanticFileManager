plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.bongballe.data.llm.impl"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":data:llm:api"))
  implementation(project(":data:files:api"))
  implementation(project(":data:index:api"))
  implementation(project(":libs:base"))
  implementation(project(":libs:extract:api"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.litertlm.android)
  implementation(libs.logcat)

  testImplementation(libs.bundles.common.test)
}
