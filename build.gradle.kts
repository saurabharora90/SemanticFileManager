import com.android.build.api.dsl.CommonExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.dependency.guard) apply false
    alias(libs.plugins.detekt) apply true
    alias(libs.plugins.foundry.root) apply true
    alias(libs.plugins.foundry.base) apply true
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization ) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.objectbox) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.sort.dependencies) apply true
    alias(libs.plugins.spotless) apply true
}

subprojects {
    // Foundry passes this to silence warnings on JDK 24+, but JDK 21 refuses to start with it
    tasks.withType<Test>().configureEach {
        maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        systemProperty(
            "robolectric.dependency.repo.url",
            System.getProperty("robolectric.dependency.repo.url")
                ?: "https://maven-central.storage-download.googleapis.com/maven2",
        )
        doFirst { jvmArgs = jvmArgs.orEmpty() - "--sun-misc-unsafe-memory-access=allow" }
    }
    plugins.withId("com.android.base") {
        extensions.configure<CommonExtension>("android") {
            lint.warningsAsErrors = true
        }
    }
    plugins.withId("io.gitlab.arturbosch.detekt") {
        dependencies {
            // use your version
            detektPlugins(libs.detekt.compose.rules)
        }
    }
}
