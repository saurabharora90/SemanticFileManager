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
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.logcat)
  implementation(libs.mlkit.genai.prompt)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
