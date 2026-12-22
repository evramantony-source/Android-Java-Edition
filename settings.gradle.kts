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

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version("1.0.0")
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "VerdantLauncher"

include(":app")
include(":core")
include(":inputmap")
include(":engine")
include(":ui")
include(":feature-accounts")
include(":feature-instances")
include(":feature-browse")
include(":controls")
include(":feature-controls")
include(":feature-settings")
include(":feature-diagnostics")
include(":studio-kit")
include(":feature-skins")
include(":feature-skin-search")
include(":feature-capes")
include(":feature-resourcepacks")
include(":feature-worlds")
include(":feature-seeds")
include(":feature-servers")
include(":feature-screenshots")
include(":feature-stats")
include(":feature-news")
include(":feature-widgets")
include(":feature-quicksettings")
include(":feature-gamepad")
include(":feature-modprofiles")
include(":feature-modadvice")
include(":feature-sync")
include(":feature-server")
