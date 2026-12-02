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

rootProject.name = "StikSound"

include(":app")
include(":core:domain")
include(":core:rust-bridge")
include(":core:media")
include(":core:data")
include(":core:network")
include(":core:ui")
include(":feature:editor")
include(":feature:camera")
include(":feature:library")
include(":feature:whatsapp")
