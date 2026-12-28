pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        // `scripts/fetch.sh` puts the parts of Oriel here.
        exclusiveContent {
            forRepository { maven(uri("libs")) }
            filter { includeGroup("com.oriel") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "oriel-mobile-android"
include(":app", ":core:agents", ":core:autofill", ":core:security", ":core:vault")
