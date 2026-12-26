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
include(":data:embedding")
include(":data:files")
include(":data:index")
include(":libs:base")
include(":libs:extract")
include(":libs:model")
include(":libs:redact")
include(":features:browser")
include(":libs:testing:evals")
include(":libs:testing:screenshot")
include(":libs:theme")
