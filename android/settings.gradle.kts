pluginManagement {
    includeBuild("build-logic")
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

rootProject.name = "taxi-friendly-aid"

// Only modules with real content are listed. docs/ARCHITECTURE.md has the full
// module map and the phase in which each remaining module is introduced.
include(":core:common")
include(":core:model")
include(":core:domain")
include(":core:designsystem")
include(":core:ui")
include(":core:datastore")
include(":core:network")
include(":core:data")
include(":core:testing")
include(":feature:auth")
include(":feature:profile")
include(":app")
