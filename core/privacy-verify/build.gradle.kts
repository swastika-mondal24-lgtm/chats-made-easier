// Build file for :core:privacy-verify, the residual privacy scanner (step 6).
// Plain Kotlin (JVM), like :core:privacy, but deliberately NOT depending on it:
// a second check that reused the first engine's code would share its blind spots
// (ADR 0011). The only main dependency is :core:model.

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
    // `api`: verify() takes a MaskedMessage and results map to PrivacyStatus.
    api(project(":core:model"))
    testImplementation(libs.junit)
    // Tests only: CombinedRecallTest runs the step 5 engine first, then this
    // scanner, to measure how many of the engine's misses the scanner recovers.
    // The scanner's own code cannot see :core:privacy; Gradle enforces that.
    testImplementation(project(":core:privacy"))
}
