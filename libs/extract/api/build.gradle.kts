plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.extract.api"
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":libs:model"))
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.bundles.common.test)
}
