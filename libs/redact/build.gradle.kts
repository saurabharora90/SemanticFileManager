plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.redact"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":libs:model"))
  implementation(project(":libs:base"))
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.bundles.common.test)
}
