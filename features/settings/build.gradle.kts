plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.features.settings"
}

foundry {
  features {
    compose()
    metro()
  }
  android {
    features {
      snapshotTests()
    }
  }
}

dependencies {
  implementation(platform(libs.compose.bom))
  implementation(project(":data:embedding:api"))
  implementation(project(":data:files:api"))
  implementation(project(":data:index:api"))
  implementation(project(":data:llm:api"))
  implementation(project(":data:preferences:api"))
  implementation(project(":libs:base"))
  implementation(project(":libs:design"))
  implementation(project(":libs:model"))
  implementation(project(":libs:theme"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.bundles.compose)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)
  implementation(libs.metrox.viewmodel)
  implementation(libs.metrox.viewmodel.compose)

  testImplementation(project(":data:testing:fakes"))
  testImplementation(project(":libs:testing:screenshot"))
  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
