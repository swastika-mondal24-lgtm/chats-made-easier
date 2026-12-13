package io.github.swastikamondal24.chatsmadeeasier.core.assist

/**
 * How the model should write one reply. [temperature] near 0 picks the most
 * likely words (facts, lists, labels); higher varies the wording (drafts).
 * [maxTokens] caps the reply, so a small model that starts to ramble or loop
 * stops in seconds instead of minutes.
 */
data class Sampling(val temperature: Double, val maxTokens: Int) {
    companion object {
        /** Answers about the chat: stick to the most likely reading. */
        val EXACT = Sampling(temperature = 0.2, maxTokens = 400)

        /** Line lists that code reads back (decisions, timetable, mood labels). */
        val LIST = Sampling(temperature = 0.1, maxTokens = 700)

        /** Reply drafts and announcements: some variety is the point. */
        val DRAFT = Sampling(temperature = 0.7, maxTokens = 300)
    }
}

/**
 * Text in, text out: the only thing this module needs from a model. The app
 * wraps the loaded LiteRT-LM model in one; tests pass a fake that returns
 * canned text. (Python: a callable `generate(prompt, sampling, on_piece) -> str`.)
 *
 * `suspend` means the call may pause without blocking a thread (like an
 * `async def` in Python); [onPiece] receives the reply as it streams so the
 * screen can show it growing.
 */
fun interface TextGenerator {
    suspend fun generate(prompt: String, sampling: Sampling, onPiece: (String) -> Unit): String
}
