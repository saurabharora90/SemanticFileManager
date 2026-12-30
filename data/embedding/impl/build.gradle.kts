plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.embedding.impl"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":data:embedding:api"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)
  implementation(libs.mlkit.genai.embedding)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
