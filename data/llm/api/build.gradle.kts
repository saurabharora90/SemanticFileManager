plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.data.llm.api"
}

dependencies {
  api(project(":libs:model"))
}
