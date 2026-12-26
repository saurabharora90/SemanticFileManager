plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.embedding.api"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.bundles.common.test)
}
