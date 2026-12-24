plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.oriel.security"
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

dependencies {
    api(libs.fragment)
    implementation(project(":core:vault"))
    implementation(libs.biometric)
    implementation(libs.core.ktx)
    implementation(libs.work)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.test.runner)
}
