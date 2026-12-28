plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.oriel.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.oriel.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 6
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // Without the key of the releases, builds have the one of this computer.
    val releaseKey = providers.environmentVariable("ORIEL_KEYSTORE").orNull
    if (releaseKey != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseKey)
            storeType = "pkcs12"
            storePassword = providers.environmentVariable("ORIEL_KEYSTORE_PASSWORD").get()
            keyAlias = "oriel"
            keyPassword = storePassword
        }
    }
    flavorDimensions += "store"
    productFlavors {
        create("play") { dimension = "store" }
        // Without anything that is not free software.
        create("free") {
            dimension = "store"
            applicationIdSuffix = ".free"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (releaseKey == null) "debug" else "release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    androidResources { generateLocaleConfig = true }
    // Google cannot read what it would put in here, and neither can anybody else.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    lint {
        warningsAsErrors = true
        // It crashes on them now and then, and they are not part of the app.
        ignoreTestSources = true
        // New versions come in reviewed updates.
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // `targetSdk` goes up after testing what changes with it.
        disable += "OldTargetApi"
        // That library is for apps that ask for passkeys. This one has them, since Android 14.
        disable += "CredentialDependency"
    }
}

// Hilt comes with one that cannot read this version of Kotlin yet.
configurations.configureEach { resolutionStrategy.force(libs.kotlin.metadata) }

dependencies {
    implementation(project(":core:agents"))
    implementation(project(":core:autofill"))
    implementation(project(":core:security"))
    implementation(project(":core:vault"))
    implementation(libs.oriel.design)
    implementation(libs.hilt)
    implementation(libs.hilt.viewmodel)
    ksp(libs.hilt.compiler)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.core.ktx)
    implementation(libs.autofill)
    implementation(libs.biometric)
    implementation(libs.credentials)
    implementation(libs.okhttp)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.uiautomator)
    debugImplementation(libs.compose.test.manifest)
}
