// Build file for :core:parser. Plain Kotlin (JVM): turns WhatsApp export text
// into RawMessage objects and an ImportReport. No Android dependency, so its
// tests run on any computer in seconds.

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
    // `api`, not `implementation`: the parser's public functions return model
    // types (RawMessage, ImportReport), so callers need the model on their classpath too.
    api(project(":core:model"))
    testImplementation(libs.junit)
}

tasks.test {
    // Tests read the synthetic fixtures shared by all modules.
    systemProperty("fixturesDir", rootProject.file("testing/fixtures").absolutePath)
}
