package io.github.swastikamondal24.chatsmadeeasier.core.llm

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.NoRepeatNgramConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.map

/**
 * Runs a model with LiteRT-LM, on the GPU when the phone allows it, else on
 * the CPU (step 12, ADR 0018).
 *
 * @param cacheDir app-private folder where LiteRT-LM keeps compiled GPU
 *   programs, so the second load is faster. Holds no chat text.
 */
class LiteRtRuntime(private val cacheDir: File, private val useGpu: Boolean = true) : ModelRuntime {
    override fun load(file: File): LocalModel {
        // The cache folder must exist: LiteRT-LM writes compiled programs there
        // and fails to start if it cannot.
        cacheDir.mkdirs()
        // GPU first: several times faster on the S24+. Some phones have no
        // usable OpenCL driver; then the CPU runs it (slower, same answers).
        val gpu = if (useGpu) runCatching { open(file, Backend.GPU()) } else null
        gpu?.getOrNull()?.let { return LiteRtModel(it, "GPU") }
        val cpu = runCatching { open(file, Backend.CPU()) }
        cpu.getOrNull()?.let { return LiteRtModel(it, "CPU") }
        // Both failed: keep both reasons, so the screen can show what went wrong.
        throw ModelLoadException(
            listOfNotNull(
                gpu?.exceptionOrNull()?.let { "GPU: ${describe(it)}" },
                cpu.exceptionOrNull()?.let { "CPU: ${describe(it)}" }
            ).joinToString("\n")
        )
    }

    private fun open(file: File, backend: Backend): Engine = Engine(
        EngineConfig(
            modelPath = file.absolutePath,
            backend = backend,
            // Prompt plus reply. Set explicitly: the model's own default can be
            // far larger (more memory) or smaller (long Hindi prompts would not fit).
            maxNumTokens = MAX_TOKENS,
            cacheDir = cacheDir.path
        )
    ).also { it.initialize() }

    companion object {
        /** Assist prompts stay under about 3,000 tokens (ContextPicker's budget), leaving room for the reply. */
        const val MAX_TOKENS = 4096
    }
}

/** Longest exact token run that may appear twice in one reply. */
private const val NO_REPEAT_NGRAM = 16

/** The model could not start on any backend. The message names each backend's error. */
class ModelLoadException(message: String) : RuntimeException(message)

/** Class and message of an error, for the screen (no chat text is ever in a load error). */
fun describe(error: Throwable): String =
    (error::class.java.simpleName + ": " + (error.message ?: "")).take(MAX_ERROR_CHARS)

private const val MAX_ERROR_CHARS = 400

private class LiteRtModel(private val engine: Engine, override val backend: String) : LocalModel {
    private var current: Conversation? = null

    override fun generate(prompt: String, options: GenerateOptions): Flow<String> {
        // A new conversation per prompt: each answer must depend only on the
        // masked text given now, never on an earlier chat's prompt. A reply the
        // reader stopped early may still run natively: stop it before closing.
        current?.let { stop(it) }
        val conversation = engine.createConversation(
            ConversationConfig(
                // Without this the model samples with its defaults (about
                // temperature 1.0): too random for facts from a chat.
                samplerConfig = SamplerConfig(
                    topK = options.topK,
                    topP = options.topP,
                    temperature = options.temperature
                ),
                maxOutputToken = options.maxOutputTokens
            )
        )
        current = conversation
        return conversation
            // Bans repeating any 16-token run exactly: stops the loops small
            // models fall into, without touching list formats (their lines differ).
            .sendMessageAsync(prompt, noRepeatNgramConfig = NoRepeatNgramConfig(noRepeatNgramSize = NO_REPEAT_NGRAM))
            // The library streams through a 64-piece buffer and drops pieces when
            // it is full; an unlimited buffer keeps every word.
            .buffer(Channel.UNLIMITED)
            .map { it.toString() }
    }

    override fun cancel() {
        current?.cancelProcess()
    }

    override fun close() {
        current?.let { stop(it) }
        current = null
        engine.close()
    }

    /** Stops [conversation]'s native generation, if any, then frees it. A failure here must not block the next reply. */
    private fun stop(conversation: Conversation) {
        runCatching { conversation.cancelProcess() }
        runCatching { conversation.close() }
    }
}
