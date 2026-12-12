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
    // Encrypted saved-chat storage (step 8). Packaged now so CI checks the real
    // release APK (permissions, 16 KB alignment of SQLCipher's native library);
    // no screen uses it until step 9.
    implementation(project(":core:storage"))

    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Layout inspector and previews; only in debug builds, never shipped.
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
