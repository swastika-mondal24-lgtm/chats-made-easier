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
class LiteRtRuntime(private val cacheDir: File) : ModelRuntime {
    override fun load(file: File): LocalModel {
        // GPU first: several times faster on the S24+. Some phones have no
        // usable OpenCL driver; then the CPU runs it (slower, same answers).
        val gpu = runCatching { open(file, Backend.GPU()) }
        val (engine, name) = gpu.getOrNull()?.let { it to "GPU" } ?: (open(file, Backend.CPU()) to "CPU")
        return LiteRtModel(engine, name)
    }

    private fun open(file: File, backend: Backend): Engine =
        Engine(EngineConfig(modelPath = file.absolutePath, backend = backend, cacheDir = cacheDir.path))
            .also { it.initialize() }
}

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
