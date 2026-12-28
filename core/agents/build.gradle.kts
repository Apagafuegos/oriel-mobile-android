plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.oriel.agents"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig { minSdk = 29 }
    lint {
        warningsAsErrors = true
        // It crashes on them now and then, and they are not part of the app.
        ignoreTestSources = true
        // New versions come in reviewed updates.
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

android.testOptions.unitTests { isReturnDefaultValues = true }

dependencies {
    api(project(":core:vault"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.json)
}
