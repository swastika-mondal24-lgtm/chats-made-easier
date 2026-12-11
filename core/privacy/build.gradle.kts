// Build file for :core:privacy. Plain Kotlin (JVM): turns RawMessages into
// MaskedMessages plus a tag map (alias -> real value). No Android and no
// third-party libraries, so every rule is auditable and tested on any computer.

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
    // `api`: the public functions take RawMessage and return MaskedMessage.
    api(project(":core:model"))
    testImplementation(libs.junit)
}
