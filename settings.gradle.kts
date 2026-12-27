pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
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
include(":libs:base")
include(":libs:design")
include(":libs:extract:api")
include(":libs:extract:impl")
include(":libs:model")
include(":libs:redact:api")
include(":libs:redact:impl")
include(":features:browser")
include(":libs:testing:screenshot")
include(":libs:testing:roborazzi")
include(":libs:theme")
