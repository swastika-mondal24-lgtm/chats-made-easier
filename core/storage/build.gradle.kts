// Build file for :core:storage (Phase 1, step 8; ADR 0013). An Android library:
// the encrypted database for saved chats.
//
// Why Android and not plain Kotlin like the other core modules: Room generates
// platform-specific code, the production driver (SQLCipher) is a native Android
// library, and the wrapping key lives in Android Keystore. The pure parts (key
// envelope format, key lifecycle decisions, file layout) have no Android imports
// and are tested on the JVM in src/test; everything that touches SQLCipher or
// Keystore is tested on an emulator in CI and on the S24+ (src/androidTest).

plugins {
    alias(libs.plugins.android.library)
    // KSP runs Room's annotation processor, which writes the DAO and database code.
    alias(libs.plugins.ksp)
    // Room's Gradle plugin exports the table layout as JSON for review and migrations.
    alias(libs.plugins.androidx.room3)
}

android {
    namespace = "io.github.swastikamondal24.chatsmadeeasier.core.storage"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Same rules as :app: any warning fails the build.
        warningsAsErrors = true
        abortOnError = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }
}

room3 {
    // Committed to the repository. CI fails if a build changes it without the
    // change being committed (see .github/workflows/android.yml), so every schema
    // change is visible in review and gets a migration.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    // `api`: the store's public functions take VerifiedConversation, AliasContinuation
    // and ImportOptions from :core:ingestion, and model types from :core:model.
    api(project(":core:model"))
    api(project(":core:ingestion"))

    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)
    // SQLCipher declares androidx.sqlite as `implementation`, so the app must add it.
    implementation(libs.androidx.sqlite)
    implementation(libs.sqlcipher.android)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
