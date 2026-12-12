// Build file for :core:llm (Phase 2, step 12; ADR 0018). An Android library:
// installs, checks and runs the on-device language model.
//
// The pure parts (the pinned model list, installing a file with a SHA-256
// check) use only java.io and are tested on the JVM in src/test. The runtime
// (LiteRT-LM, a native library) is only reachable through the LocalModel
// interface, so the app's tests use a fake and never load native code.

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.swastikamondal24.chatsmadeeasier.core.llm"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 29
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

dependencies {
    // Google's on-device LLM runtime (successor of MediaPipe LLM Inference).
    // No network: the model file is picked by the person (ADR 0018).
    implementation(libs.litertlm.android)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}
