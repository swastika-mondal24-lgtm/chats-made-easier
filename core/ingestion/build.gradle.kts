// Build file for :core:ingestion (Phase 1, step 7). Plain Kotlin (JVM): turns a
// shared export (text or ZIP) into a masked, verified conversation. It is the
// only module that uses both privacy modules, so :core:privacy-verify stays
// independent of :core:privacy (ADR 0011). No Android, no third-party libraries:
// ZIP reading uses the JDK's java.util.zip.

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
    // `api`: results expose model types, parser outcomes and scanner findings.
    api(project(":core:model"))
    api(project(":core:parser"))
    api(project(":core:privacy-verify"))
    // `implementation`: the masking engine is an internal detail. Callers never see
    // its tag map; IdentityVault exposes a narrow view, raw entries behind an opt-in.
    implementation(project(":core:privacy"))
    testImplementation(libs.junit)
}

tasks.test {
    // Tests read the synthetic fixtures shared by all modules.
    systemProperty("fixturesDir", rootProject.file("testing/fixtures").absolutePath)
}
