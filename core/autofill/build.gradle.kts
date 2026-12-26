plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.oriel.autofill"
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

val design = configurations.create("design") { isTransitive = false }

android.testOptions.unitTests {
    isReturnDefaultValues = true
    // The words come from oriel-design, and a test on this computer cannot read resources of Android.
    all {
        val files: FileCollection = design
        it.inputs.files(files)
        it.jvmArgumentProviders += CommandLineArgumentProvider {
            listOf("-Doriel.design=${files.singleFile}")
        }
    }
}

dependencies {
    implementation(libs.coroutines)
    implementation(libs.okhttp)
    design(libs.oriel.design) { artifact { type = "aar" } }
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
