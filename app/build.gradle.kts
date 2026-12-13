// Build file for the :app module, the Android application itself.
// Kotlin compilation is built into the Android Gradle Plugin 9, so no separate
// Kotlin Android plugin is applied. The Compose plugin adds the Compose compiler.

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    // The Kotlin package for generated code (for example the R class).
    namespace = "io.github.swastikamondal24.chatsmadeeasier"
    // The Android API the code is compiled against: Android 17, minor release 2.
    // Current Compose libraries need at least 37.1. Changing compileSdk only
    // unlocks newer APIs; it does not change which phones can install the app.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        // The app's permanent identity on the device and on Google Play.
        applicationId = "io.github.swastikamondal24.chatsmadeeasier"
        // Oldest Android version that can install the app: Android 10.
        minSdk = 29
        // Android version whose behaviour rules the app is tested against.
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // Runs the Compose UI tests in src/androidTest on a device or emulator.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // R8 shrinks and obfuscates release builds, and removes unused code.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        // Java bytecode level. Kotlin's jvmTarget follows this automatically.
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        // Any lint warning fails the build, so problems are fixed, not ignored.
        warningsAsErrors = true
        abortOnError = true
        // These checks only say "a newer version exists". Dependabot handles
        // updates, so they would just make CI fail whenever a release ships.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }
}

dependencies {
    implementation(project(":core:model"))
    // Step 9a: the import pipeline and review session (pure Kotlin modules).
    implementation(project(":core:ingestion"))
    // Encrypted saved-chat storage (step 8), used for saved chats since step 9b
    // (only through importing/StoreShelf.kt).
    implementation(project(":core:storage"))
    implementation(project(":core:analysis"))
    implementation(project(":core:llm"))
    // Step 13: prompts, context picking and result checks for Assist.
    implementation(project(":core:assist"))
    // Step 14a (ADR 0024): optional cloud AI with the person's own key. No third-party library.
    implementation(project(":core:cloud"))

    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Layout inspector and previews; only in debug builds, never shipped.
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // On-device UI tests (Compose test rule); never shipped.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
    // Hosts composables in tests; debug-only, so never in the release APK.
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
