package io.github.swastikamondal24.chatsmadeeasier.core.llm

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import kotlinx.coroutines.flow.Flow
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

    private fun open(file: File, backend: Backend): Engine =
        Engine(EngineConfig(modelPath = file.absolutePath, backend = backend, cacheDir = cacheDir.path))
            .also { it.initialize() }
}

/** The model could not start on any backend. The message names each backend's error. */
class ModelLoadException(message: String) : RuntimeException(message)

/** Class and message of an error, for the screen (no chat text is ever in a load error). */
fun describe(error: Throwable): String =
    (error::class.java.simpleName + ": " + (error.message ?: "")).take(MAX_ERROR_CHARS)

private const val MAX_ERROR_CHARS = 400

private class LiteRtModel(private val engine: Engine, override val backend: String) : LocalModel {
    private var current: Conversation? = null

    override fun generate(prompt: String): Flow<String> {
        // A new conversation per prompt: each answer must depend only on the
        // masked text given now, never on an earlier chat's prompt.
        current?.close()
        val conversation = engine.createConversation(ConversationConfig())
        current = conversation
        return conversation.sendMessageAsync(prompt).map { it.toString() }
    }

    override fun cancel() {
        current?.cancelProcess()
    }

    override fun close() {
        current?.close()
        current = null
        engine.close()
    }
}
