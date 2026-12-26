plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.bongballe.libs.testing.evals"
}

dependencies {
  api(project(":data:embedding"))
  api(project(":data:files"))
  api(project(":data:index"))
  api(project(":libs:extract"))
  api(project(":libs:model"))
  api(project(":libs:redact"))
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.bundles.common.test)
}
