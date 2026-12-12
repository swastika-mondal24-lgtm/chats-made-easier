// Build file for :core:assist (Phase 2, step 13). Plain Kotlin (JVM): turns a
// question or task plus the chat's masked messages into a prompt, and the
// model's text back into checked results (ADR 0019). It never loads a model:
// the app passes a TextGenerator, so every rule here is tested on the JVM with
// a fake model. No Android, no third-party libraries beyond coroutines.

plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // `api`: inputs and results use AnalysisMessage, Period and Alias.
    api(project(":core:analysis"))
    // Cancelling a long run (ensureActive between chunks).
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
