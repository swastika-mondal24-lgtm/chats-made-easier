// Build file for :core:analysis (Phase 1, step 11). Plain Kotlin (JVM): exact
// chat statistics computed from checked, masked messages only (ADR 0017).
// No Android, no third-party libraries.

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
    // `api`: results use model types (Alias, MessageKind).
    api(project(":core:model"))
    // `implementation`: only to accept a VerifiedConversation as input.
    implementation(project(":core:ingestion"))
    testImplementation(libs.junit)
}
