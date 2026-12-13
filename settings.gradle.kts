// settings.gradle.kts: read first by Gradle. It says where to download plugins
// and libraries from, and which modules make up the project.

pluginManagement {
    repositories {
        // Google's repository is only asked for Google and AndroidX artifacts.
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
    // Modules may not declare their own repositories: one list, reviewed here.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "chats-made-easier"

// Each include is a module (ADR 0006: modules are added when their step needs them).
include(":app")
include(":core:model")
include(":core:parser")
include(":core:privacy")
include(":core:privacy-verify")
include(":core:ingestion")
include(":core:storage")
include(":core:analysis")
include(":core:llm")
include(":core:assist")
include(":core:cloud")
