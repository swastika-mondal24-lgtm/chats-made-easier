package io.github.swastikamondal24.chatsmadeeasier.core.llm

import java.io.File
import kotlinx.coroutines.flow.Flow

/**
 * A loaded on-device model. Text in, text out, streamed piece by piece.
 *
 * Only masked text is ever passed in (ADR 0014, ADR 0018): the caller builds
 * prompts from analysis input, never from originals or saved names.
 *
 * AutoCloseable (Python: a context manager; C++: RAII): [close] frees the
 * native memory (hundreds of MB), so a model is loaded only while needed.
 */
interface LocalModel : AutoCloseable {
    /** Which hardware runs it, for the speed test report. */
    val backend: String

    /** Streams the reply to one self-contained [prompt] (no memory of earlier calls). */
    fun generate(prompt: String): Flow<String>

    /** Stops a reply that is being generated. */
    fun cancel()
}

/** Loads model files. The app uses [LiteRtRuntime]; tests use a fake. */
fun interface ModelRuntime {
    /** Slow (seconds) and memory-hungry: call off the main thread. */
    fun load(file: File): LocalModel
}
