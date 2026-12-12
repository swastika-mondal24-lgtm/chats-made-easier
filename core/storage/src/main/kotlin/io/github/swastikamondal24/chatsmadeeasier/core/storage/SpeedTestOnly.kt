package io.github.swastikamondal24.chatsmadeeasier.core.storage

/**
 * Marks storage API that exists only for the debug speed test (step 10).
 *
 * Kotlin's opt-in mechanism: calling a marked function is a compile error
 * unless the caller writes `@OptIn(SpeedTestOnly::class)`. (Python has no
 * equivalent; think of a C++ function you can only call after including a
 * header named "do_not_use_in_release.h".) The release app's code never opts
 * in, and R8 removes the unused function from the release APK.
 */
@RequiresOptIn(
    message = "Only the debug speed test may use this. It creates a separate store for synthetic chats.",
    level = RequiresOptIn.Level.ERROR
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class SpeedTestOnly
