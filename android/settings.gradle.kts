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
rootProject.name = "Pulse"
// :wear (TicWatch Pro 5 app) dropped — GPS is phone-assisted via the Fitbit Air; no watch.
include(":core", ":ui", ":app", ":tablet")
