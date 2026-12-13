package io.github.swastikamondal24.chatsmadeeasier.model

import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LocalModel
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelSpec
import java.io.InputStream

/** A file the person picked: how to open it, and the size the picker reported (null if unknown). */
class ModelFile(val open: () -> InputStream, val size: Long?) {
    override fun toString(): String = "ModelFile(<uri>, size=$size)"
}

/** One run of the speed check. Times in milliseconds. */
data class SpeedResult(
    val model: String,
    val backend: String,
    val loadMs: Long,
    val firstPieceMs: Long,
    val pieces: Int,
    val generateMs: Long,
    val reply: String
) {
    /** Streamed pieces per second after the first one: close to tokens per second. */
    val piecesPerSecond: Double
        get() = if (generateMs > firstPieceMs) (pieces - 1) * 1000.0 / (generateMs - firstPieceMs) else 0.0
}

/**
 * The on-device model, as the view model uses it (step 12). Every call is
 * safe from the main thread. [NONE] is for tests and builds without a model.
 */
interface ModelManager {
    val available: Boolean

    suspend fun installed(): ModelSpec?

    suspend fun install(file: ModelFile, onProgress: (Long) -> Unit, isCancelled: () -> Boolean): InstallResult

    suspend fun delete(): Boolean

    /** Loads the model, answers one fixed synthetic prompt, closes it. Null if it could not run. */
    suspend fun speedCheck(): SpeedResult?

    /**
     * Step 13: loads the installed model and keeps it loaded until the caller
     * closes it (the Assist screen holds it while open). Null when no model is
     * installed or it could not load. Slow (seconds) and uses hundreds of MB.
     */
    suspend fun load(): LocalModel? = null

    /** Why the last speed check or load failed (error class and message), for the screen. Null if it did not. */
    val lastError: String? get() = null

    companion object {
        val NONE: ModelManager = object : ModelManager {
            override val available = false

            override suspend fun installed(): ModelSpec? = null

            override suspend fun install(
                file: ModelFile,
                onProgress: (Long) -> Unit,
                isCancelled: () -> Boolean
            ): InstallResult = InstallResult.Failed

            override suspend fun delete() = true

            override suspend fun speedCheck(): SpeedResult? = null
        }

        /**
         * The speed check's prompt: a made-up, already masked Hinglish chat
         * (tags, not names), so it also shows that the model reads Hindi.
         */
        const val SPEED_PROMPT =
            "Here is part of a group chat. Names are hidden as tags.\n" +
                "PERSON_1: kal lab report submit karna hai, 5 baje tak\n" +
                "PERSON_2: mera part ready hai, graphs PERSON_3 karega\n" +
                "PERSON_3: theek hai, raat tak bhej dunga\n" +
                "PERSON_1: aur viva Friday ko hai, sab log 10 baje aana\n" +
                "Summarise in three short English bullet points: what is due, when, and who does what."
    }
}
