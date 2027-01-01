pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven {
            name = "GoogleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            mavenContent {
                releasesOnly()
            }
        }
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven {
            name = "GoogleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            mavenContent {
                releasesOnly()
            }
        }
        mavenCentral()
    }
}

rootProject.name = "SemanticFileManager"
include(":app")
include(":data:embedding:api")
include(":data:embedding:impl")
include(":data:files:api")
include(":data:files:impl")
include(":data:index:api")
include(":data:index:impl")
include(":data:llm:api")
include(":data:llm:impl")
include(":data:preferences:api")
include(":data:preferences:impl")
include(":data:testing:fakes")
include(":libs:base")
include(":libs:design")
include(":libs:extract:api")
include(":libs:extract:impl")
include(":libs:model")
include(":libs:redact:api")
include(":libs:redact:impl")
include(":features:cleanup")
include(":features:files")
include(":features:now")
include(":features:search")
include(":features:settings")
include(":libs:testing:screenshot")
include(":libs:testing:roborazzi")
include(":libs:theme")
