// Build file for :core:cloud (Phase 2, step 14a, ADR 0024). Plain Kotlin (JVM):
// sends a prompt to a cloud model the person chose (Claude first) with their
// own API key, straight from the phone, and streams the reply back. No server
// of ours sits in between, and there are no third-party libraries: HTTPS uses
// the JDK's HttpsURLConnection (Android has the same class) and JSON is read
// by a small reader here. That keeps the dependency list (ADR 0007) unchanged
// and every rule testable on the JVM with a fake transport.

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
    // `api`: the cloud model is handed to Assist as a TextGenerator.
    api(project(":core:assist"))
    // The independent scanner re-checks every masked prompt before it leaves.
    implementation(project(":core:privacy-verify"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
