plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.oriel.vault"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    lint {
        warningsAsErrors = true
        // It crashes on them now and then, and they are not part of the app.
        ignoreTestSources = true
        // New versions come in reviewed updates.
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

android.testOptions.unitTests {
    isReturnDefaultValues = true
    // The core for this computer, see `scripts/fetch.sh`.
    all {
        it.systemProperty("jna.library.path", rootDir.resolve("libs/host").path)
        it.inputs.dir(rootDir.resolve("libs/host"))
    }
}

dependencies {
    api(libs.oriel.core)
    api(libs.coroutines)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.jna)
    testImplementation(libs.json)
}
