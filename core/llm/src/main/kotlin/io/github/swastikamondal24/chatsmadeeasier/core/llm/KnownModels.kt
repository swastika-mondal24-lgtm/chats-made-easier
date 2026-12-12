package io.github.swastikamondal24.chatsmadeeasier.core.llm

/**
 * One model file the app accepts. The SHA-256 is the file's own hash as
 * published by Hugging Face for that exact file (Git LFS object id), so a
 * file that differs by a single byte is refused.
 *
 * @property sizeBytes exact file size: checked before copying 2-4 GB, so an
 *   unknown file is refused at once instead of after a long copy.
 */
data class ModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Where the person downloads it (shown on screen; the app itself never downloads). */
    val source: String,
    val licence: String
)

/**
 * The models this version of the app supports (ADR 0018). Both are Gemma 4,
 * trained on 140+ languages including Hindi. Gemma 3 1B was not chosen: it
 * understands English only.
 *
 * Pinning means an update to a model on Hugging Face needs an app update. That
 * is deliberate: a model is code-like (it decides what the app tells people),
 * so the app runs only files that were reviewed with it.
 */
object KnownModels {
    val GEMMA_4_E2B = ModelSpec(
        id = "gemma-4-e2b",
        displayName = "Gemma 4 E2B",
        fileName = "gemma-4-E2B-it.litertlm",
        sizeBytes = 2_588_147_712L,
        sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        source = "huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
        licence = "Apache-2.0"
    )

    val GEMMA_4_E4B = ModelSpec(
        id = "gemma-4-e4b",
        displayName = "Gemma 4 E4B",
        fileName = "gemma-4-E4B-it.litertlm",
        sizeBytes = 3_659_530_240L,
        sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
        source = "huggingface.co/litert-community/gemma-4-E4B-it-litert-lm",
        licence = "Apache-2.0"
    )

    /** Recommended first. */
    val ALL: List<ModelSpec> = listOf(GEMMA_4_E2B, GEMMA_4_E4B)

    fun bySize(size: Long): List<ModelSpec> = ALL.filter { it.sizeBytes == size }

    fun byId(id: String): ModelSpec? = ALL.firstOrNull { it.id == id }
}
