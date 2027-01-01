plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.testing.fakes"
}

dependencies {
  api(project(":data:files:api"))
  api(project(":data:index:api"))
  api(project(":data:llm:api"))
  api(project(":data:preferences:api"))
  api(project(":libs:base"))
  api(project(":libs:model"))
  api(libs.kotlinx.coroutines.core)
}
