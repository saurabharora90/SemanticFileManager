plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.foundry.base)
}

android {
  namespace = "dev.bongballe.libs.extract.impl"
  testOptions {
    unitTests.isIncludeAndroidResources = true
  }
}

foundry {
  features {
    metro()
  }
}

dependencies {
  api(project(":libs:extract:api"))
  implementation(project(":libs:base"))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.exifinterface)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logcat)
  implementation(libs.play.services.base)
  implementation(libs.play.services.mlkit.text.recognition)
  implementation(libs.play.services.mlkit.text.recognition.chinese)
  implementation(libs.play.services.mlkit.text.recognition.devanagari)
  implementation(libs.play.services.mlkit.text.recognition.japanese)
  implementation(libs.play.services.mlkit.text.recognition.korean)

  testImplementation(libs.bundles.common.test)
  testImplementation(libs.robolectric)
}
