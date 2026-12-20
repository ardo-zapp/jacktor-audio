pluginManagement {
    repositories {
        google()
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

apply(from = "../android-sdk.gradle")

rootProject.name = "JacktorAudioPanel"
include(":composeApp")
include(":androidApp")
include(":desktopApp")
