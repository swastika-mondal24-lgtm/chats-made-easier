// Root build file. It declares plugin versions once (from the version catalog)
// without applying them; each module then applies only the plugins it needs.
// It also defines the ktlint code-style tasks for the whole repository.

plugins {
    // `base` gives the root project the standard `check` and `build` tasks.
    base
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room3) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// ktlint runs as a plain Java program from a pinned Maven artifact. This avoids
// a third-party Gradle plugin that would have to keep up with each Android
// Gradle Plugin release. (Approach from the ktlint documentation.)
val ktlint: Configuration = configurations.create("ktlint")

dependencies {
    ktlint(libs.ktlint.cli) {
        attributes {
            attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        }
    }
}

val ktlintFiles = listOf("**/src/**/*.kt", "**/*.kts", "!**/build/**")

val ktlintCheck = tasks.register<JavaExec>("ktlintCheck") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Checks Kotlin code style with ktlint."
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    args(ktlintFiles)
}

tasks.register<JavaExec>("ktlintFormat") {
    group = "formatting"
    description = "Fixes Kotlin code style issues with ktlint, where it can."
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    // Needed by ktlint on JDK 16+ to rewrite files.
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    args("-F", *ktlintFiles.toTypedArray())
}

tasks.check {
    dependsOn(ktlintCheck)
}

// Device tests run through the Unified Test Platform, whose own libraries
// (for example junit-platform-engine) Gradle downloads only when
// connectedAndroidTest starts. The CI build job runs no device tests, so those
// downloads never reached the shared CI cache and every emulator job fetched
// them from Maven Central, which rate-limits (HTTP 429) GitHub runners.
// The build job runs this task so the cache holds them.
tasks.register("resolveDeviceTestTools") {
    group = "help"
    description = "Downloads the device-test runner's libraries (for the CI cache)."
    val tools = listOf(":app", ":core:storage").flatMap { path ->
        project(path).configurations.filter { it.name.startsWith("unified-test-platform") && it.isCanBeResolved }
    }
    doLast {
        if (tools.isEmpty()) logger.warn("No unified-test-platform configurations found; nothing resolved.")
        tools.forEach { c -> logger.lifecycle("Resolved ${c.name}: ${c.resolve().size} files") }
    }
}
