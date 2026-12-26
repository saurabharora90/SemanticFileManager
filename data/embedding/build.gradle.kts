plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.embedding"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.mlkit.genai.embedding)

  testImplementation(libs.bundles.common.test)
}
